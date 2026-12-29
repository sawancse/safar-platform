package com.safar.services.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.RentalCheck;
import com.safar.services.entity.RentalPhoto;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import com.safar.services.repository.RentalCheckRepository;
import com.safar.services.repository.RentalPhotoRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Photos of rented appliances at delivery and return, and damage claims on the deposit.
 *
 * <ul>
 *   <li>The vendor adds photos at delivery, the customer may add their own. The vendor's are fixed once
 *       the job has started, so they can't be made up afterwards.</li>
 *   <li>At the return the vendor says "all fine" (full refund) or reports damage per item. Without
 *       delivery photos of that item only a missing piece can be claimed.</li>
 *   <li>The customer has 48 hours to agree or disagree. Agreed: settled at once. Otherwise an admin
 *       decides; until then the deposit stays on hold.</li>
 * </ul>
 * Callers check who is asking (login, or the vendor's job link) and pass the side.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RentalCheckService {

    public enum Side { VENDOR, CUSTOMER, ADMIN }

    /** Per item, per stage, per side. */
    static final int MAX_PHOTOS = 10;
    static final int MAX_PHOTOS_PER_BOOKING = 200;
    static final int ANSWER_HOURS = 48;
    /** The customer can still photograph a delivered item for this long after the job started. */
    static final int CUSTOMER_DELIVERY_HOURS = 12;
    static final Set<String> KINDS = Set.of("BROKEN", "NOT_WORKING", "DIRTY", "MISSING");

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final EventBookingRepository bookings;
    private final RentalPhotoRepository photos;
    private final RentalCheckRepository checks;
    private final RentalPhotoStore store;
    private final DepositService deposits;
    private final EventBookingVendorRepository assignments;
    private final PartnerVendorRepository vendors;
    private final KafkaTemplate<String, String> kafka;

    public record Item(String key, String label, int qty) {}
    public record Photo(UUID id, String stage, String side, String itemKey, String url, OffsetDateTime at, boolean removable) {}
    public record ClaimLine(String itemKey, String label, String kind, Long amountPaise, String note) {}
    public record Claim(String status, List<ClaimLine> lines, long amountPaise, OffsetDateTime claimedAt, OffsetDateTime answerBy,
                        String customerNote, Long decidedPaise, String decidedNote) {}
    public record RentalView(UUID bookingId, String bookingRef, long depositPaise, String depositStatus, List<Item> items,
                             List<Photo> photos, boolean working, String deliveryNote, Claim claim,
                             boolean canAddDelivery, boolean canAddReturn, boolean canReturn, boolean canAnswer, boolean canDecide,
                             int maxPhotos) {}
    public record Delivery(boolean working, String note) {}
    /** No lines = everything came back fine. {@code allFine} must say the same, so an empty request refunds nothing. */
    public record Return(boolean allFine, List<ClaimLine> lines) {}
    public record Row(UUID bookingId, String bookingRef, String customerName, String vendorName, long depositPaise, long claimPaise,
                      String status, OffsetDateTime claimedAt, OffsetDateTime answerBy, Long decidedPaise) {}

    // ── View ───────────────────────────────────────────────────────────────

    public static boolean isRental(EventBooking b) {
        return "APPLIANCE_RENTAL".equals(b.getEventType()) || DepositService.depositOf(b) > 0
                || "APPLIANCE_RENTAL".equals(EventBookingService.menuType(b.getMenuDescription()));
    }

    /** Not in a transaction: the links come from another service. */
    public RentalView view(UUID bookingId, Side side) {
        EventBooking b = rental(bookingId);
        List<RentalPhoto> all = photos.findByEventBookingIdOrderByCreatedAt(bookingId);
        Map<String, String> links = store.links(all.stream().map(RentalPhoto::getFileKey).toList());
        RentalCheck c = checks.findById(bookingId).orElse(null);
        boolean delivery = canAdd(b, c, side, RentalPhoto.DELIVERY), back = canAdd(b, c, side, RentalPhoto.RETURN);
        return new RentalView(b.getId(), b.getBookingRef(), DepositService.depositOf(b), b.getDepositStatus(), items(b),
                all.stream().map(p -> new Photo(p.getId(), p.getStage(), p.getSide(), p.getItemKey(), links.get(p.getFileKey()), p.getCreatedAt(),
                        p.getSide().equals(side.name()) && (RentalPhoto.DELIVERY.equals(p.getStage()) ? delivery : back))).toList(),
                c != null && c.isWorking(), c == null ? null : c.getDeliveryNote(), claim(c),
                delivery, back, side == Side.VENDOR && canReturn(b), side == Side.CUSTOMER && openClaim(b, c),
                side == Side.ADMIN && openClaim(b, c) && !RentalCheck.WAITING.equals(c.getClaimStatus()), MAX_PHOTOS);
    }

    private static Claim claim(RentalCheck c) {
        return c == null || c.getClaimStatus() == null ? null : new Claim(c.getClaimStatus(), lines(c), c.getClaimPaise(), c.getClaimedAt(),
                c.getAnswerBy(), c.getCustomerNote(), c.getDecidedPaise(), c.getDecidedNote());
    }

    /** The rented things. Orders from our own page name them by key, storefront bookings by item id. */
    static List<Item> items(EventBooking b) {
        List<Item> out = new ArrayList<>();
        try {
            for (JsonNode i : JSON.readTree(b.getMenuDescription() == null ? "{}" : b.getMenuDescription()).path("items")) {
                String key = i.path("itemId").asText(i.path("key").asText(""));
                if (!key.isBlank() && key.length() <= 80) out.add(new Item(key, i.path("label").asText("Item"), Math.max(1, i.path("qty").asInt(1))));
            }
        } catch (Exception ignored) { /* not JSON */ }
        return out.isEmpty() ? List.of(new Item("all", "Rented items", 1)) : out;
    }

    // ── Rules: when ────────────────────────────────────────────────────────

    private static boolean canAdd(EventBooking b, RentalCheck c, Side side, String stage) {
        if (side == Side.ADMIN || b.getStatus() == EventBookingStatus.CANCELLED || b.getEventDate() == null) return false;
        boolean hasDeposit = DepositService.depositOf(b) > 0;
        boolean held = DepositService.HELD.equals(b.getDepositStatus());
        boolean paid = hasDeposit ? held || DepositService.CLAIMED.equals(b.getDepositStatus()) : CashPayment.advancePaid(b);
        if (!paid) return false;
        LocalDate today = LocalDate.now(IST);
        if (RentalPhoto.DELIVERY.equals(stage)) {
            if (c != null && c.getClaimStatus() != null) return false;
            OffsetDateTime started = b.getJobStartedAt();
            if (started != null) return side == Side.CUSTOMER && OffsetDateTime.now().isBefore(started.plusHours(CUSTOMER_DELIVERY_HOURS));
            return !today.isBefore(b.getEventDate().minusDays(1)) && !today.isAfter(b.getEventDate().plusDays(1));
        }
        if (!handedOver(b)) return false;
        if (!hasDeposit) return !today.isAfter(DepositService.rentalEnd(b).plusDays(3));
        return held || (side == Side.CUSTOMER && openClaim(b, c));
    }

    private static boolean canReturn(EventBooking b) {
        return DepositService.HELD.equals(b.getDepositStatus()) && b.getStatus() != EventBookingStatus.CANCELLED
                && handedOver(b);
    }

    /** Start code entered, or the delivery day is over. Before that a wrong tap could give the deposit away. */
    private static boolean handedOver(EventBooking b) {
        return b.getJobStartedAt() != null || (b.getEventDate() != null && LocalDate.now(IST).isAfter(b.getEventDate()));
    }

    private static boolean openClaim(EventBooking b, RentalCheck c) {
        return c != null && DepositService.CLAIMED.equals(b.getDepositStatus())
                && Set.of(RentalCheck.WAITING, RentalCheck.DISPUTED, RentalCheck.NO_ANSWER).contains(String.valueOf(c.getClaimStatus()));
    }

    // ── Photos ─────────────────────────────────────────────────────────────

    /** One photo per request, so a weak connection loses one and not all. Saving the file is outside any transaction. */
    public RentalView addPhoto(UUID bookingId, Side side, String stage, String itemKey, byte[] file) {
        checkPhoto(bookingId, side, stage, itemKey);
        String fileKey = store.store(bookingId, file);
        checkPhoto(bookingId, side, stage, itemKey);   // the upload takes time: a claim may have been made meanwhile
        photos.save(RentalPhoto.builder().eventBookingId(bookingId).stage(stage).side(side.name()).itemKey(itemKey)
                .fileKey(fileKey).createdAt(OffsetDateTime.now()).build());
        return view(bookingId, side);
    }

    private void checkPhoto(UUID bookingId, Side side, String stage, String itemKey) {
        if (!RentalPhoto.DELIVERY.equals(stage) && !RentalPhoto.RETURN.equals(stage)) throw new IllegalArgumentException("Unknown photo type");
        EventBooking b = rental(bookingId);
        if (items(b).stream().noneMatch(i -> i.key().equals(itemKey))) throw new IllegalArgumentException("This item is not in the booking");
        if (!canAdd(b, checks.findById(bookingId).orElse(null), side, stage)) {
            throw new IllegalStateException(RentalPhoto.DELIVERY.equals(stage)
                    ? "Delivery photos can't be added now" : "Return photos can't be added now");
        }
        List<RentalPhoto> all = photos.findByEventBookingIdOrderByCreatedAt(bookingId);
        long same = all.stream().filter(p -> p.getStage().equals(stage) && p.getSide().equals(side.name()) && p.getItemKey().equals(itemKey)).count();
        if (same >= MAX_PHOTOS || all.size() >= MAX_PHOTOS_PER_BOOKING) {
            throw new IllegalStateException("You can add up to " + MAX_PHOTOS + " photos per item");
        }
    }

    public RentalView removePhoto(UUID bookingId, Side side, UUID photoId) {
        EventBooking b = rental(bookingId);
        RentalPhoto p = photos.findById(photoId).filter(x -> x.getEventBookingId().equals(bookingId) && x.getSide().equals(side.name()))
                .orElseThrow(() -> new NoSuchElementException("Photo not found"));
        if (!canAdd(b, checks.findById(bookingId).orElse(null), side, p.getStage())) throw new IllegalStateException("This photo can't be removed anymore");
        photos.delete(p);
        return view(bookingId, side);
    }

    // ── Delivery ───────────────────────────────────────────────────────────

    public RentalView saveDelivery(UUID bookingId, Delivery req) {
        EventBooking b = rental(bookingId);
        RentalCheck c = checks.findById(bookingId).orElseGet(() -> RentalCheck.builder().eventBookingId(bookingId).build());
        if (!canAdd(b, c, Side.VENDOR, RentalPhoto.DELIVERY)) throw new IllegalStateException("The delivery can't be changed now");
        c.setWorking(req.working());
        c.setDeliveryNote(text(req.note(), 500));
        checks.save(c);
        return view(bookingId, Side.VENDOR);
    }

    // ── Return ─────────────────────────────────────────────────────────────

    @Transactional
    public RentalView returned(UUID bookingId, Return req) {
        EventBooking b = rental(bookingId);
        if (DepositService.depositOf(b) <= 0) throw new IllegalStateException("This booking has no deposit");
        if (DepositService.UNPAID.equals(b.getDepositStatus())) throw new IllegalStateException("The customer hasn't paid the deposit yet");
        if (!DepositService.HELD.equals(b.getDepositStatus())) throw new IllegalStateException("The return was already confirmed");
        if (!canReturn(b)) throw new IllegalStateException("You can confirm the return after the start code is entered, or from the day after delivery");
        List<ClaimLine> lines = req.lines() == null ? List.of() : req.lines();
        if (req.allFine() != lines.isEmpty()) throw new IllegalArgumentException("Choose \"All fine\" or say what is damaged");
        if (lines.isEmpty()) {
            deposits.returnedFine(b);
            log.info("Rental {} came back fine", b.getBookingRef());
            return view(bookingId, Side.VENDOR);
        }

        RentalCheck c = checks.findById(bookingId).orElseGet(() -> RentalCheck.builder().eventBookingId(bookingId).build());
        List<ClaimLine> clean = checkClaim(b, c, lines, photos.findByEventBookingIdOrderByCreatedAt(bookingId));
        long total = clean.stream().mapToLong(ClaimLine::amountPaise).sum();
        deposits.holdForClaim(b);
        OffsetDateTime now = OffsetDateTime.now();
        c.setClaimStatus(RentalCheck.WAITING);
        c.setClaimLines(write(clean));
        c.setClaimPaise(total);
        c.setClaimedAt(now);
        c.setAnswerBy(now.plusHours(ANSWER_HOURS));
        checks.save(c);
        log.info("Damage claim on {}: {} of {} paise", b.getBookingRef(), total, b.getDepositPaise());
        tell(b, c, "DAMAGE_CLAIM", Map.of());
        return view(bookingId, Side.VENDOR);
    }

    private static List<ClaimLine> checkClaim(EventBooking b, RentalCheck c, List<ClaimLine> lines, List<RentalPhoto> all) {
        Map<String, Item> items = items(b).stream().collect(Collectors.toMap(Item::key, i -> i, (x, y) -> x));
        long deposit = DepositService.depositOf(b), total = 0;
        List<ClaimLine> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ClaimLine l : lines) {
            Item item = items.get(l.itemKey());
            if (item == null) throw new IllegalArgumentException("This item is not in the booking");
            if (l.kind() == null || !KINDS.contains(l.kind())) throw new IllegalArgumentException("Say what is wrong with: " + item.label());
            if (!seen.add(item.key() + l.kind())) throw new IllegalArgumentException(item.label() + " is in the list twice");
            if (l.amountPaise() == null || l.amountPaise() < 100 || l.amountPaise() > deposit) {
                throw new IllegalArgumentException("Enter an amount between ₹1 and " + DepositService.rupees(deposit) + " for: " + item.label());
            }
            String note = text(l.note(), 300);
            if (note == null || note.length() < 5) throw new IllegalArgumentException("Describe the problem in a few words: " + item.label());
            if (!"MISSING".equals(l.kind())) {
                if (!has(all, RentalPhoto.DELIVERY, item.key())) {
                    throw new IllegalArgumentException("There are no delivery photos of " + item.label() + ", so only a missing piece can be claimed");
                }
                if (!has(all, RentalPhoto.RETURN, item.key())) throw new IllegalArgumentException("Add a photo of the damage: " + item.label());
                if ("NOT_WORKING".equals(l.kind()) && !c.isWorking()) {
                    throw new IllegalArgumentException("It was not recorded as working at delivery: " + item.label());
                }
            }
            total += l.amountPaise();
            out.add(new ClaimLine(item.key(), item.label(), l.kind(), l.amountPaise(), note));
        }
        if (total > deposit) throw new IllegalArgumentException("The claim can't be more than the deposit of " + DepositService.rupees(deposit));
        return out;
    }

    private static boolean has(List<RentalPhoto> all, String stage, String itemKey) {
        return all.stream().anyMatch(p -> RentalPhoto.VENDOR.equals(p.getSide()) && p.getStage().equals(stage) && p.getItemKey().equals(itemKey));
    }

    // ── Customer's answer ──────────────────────────────────────────────────

    /** Also after 48 hours, as long as no admin has decided. */
    @Transactional
    public RentalView answer(UUID bookingId, boolean agree, String note) {
        EventBooking b = rental(bookingId);
        RentalCheck c = open(b);
        String why = text(note, 500);
        if (!agree && (why == null || why.length() < 5)) throw new IllegalArgumentException("Tell us in a few words why you disagree");
        c.setCustomerNote(why);
        c.setAnsweredAt(OffsetDateTime.now());
        c.setClaimStatus(agree ? RentalCheck.AGREED : RentalCheck.DISPUTED);
        checks.save(c);
        if (agree) {
            settle(b, c, c.getClaimPaise());
        } else {
            tell(b, c, "DAMAGE_REVIEW", Map.of("disputed", true));
        }
        return view(bookingId, Side.CUSTOMER);
    }

    // ── Admin ──────────────────────────────────────────────────────────────

    /** The vendor gets {@code keepPaise} (0 up to the claim), the customer the rest. */
    @Transactional
    public RentalView decide(UUID adminId, UUID bookingId, Long keepPaise, String note) {
        EventBooking b = rental(bookingId);
        RentalCheck c = open(b);
        if (RentalCheck.WAITING.equals(c.getClaimStatus())) throw new IllegalStateException("The customer can still answer");
        if (keepPaise == null || keepPaise < 0 || keepPaise > c.getClaimPaise()) {
            throw new IllegalArgumentException("Enter an amount between ₹0 and the claim of " + DepositService.rupees(c.getClaimPaise()));
        }
        String why = text(note, 500);
        if (why == null || why.length() < 5) throw new IllegalArgumentException("Write why: the customer and the vendor both see it");
        c.setClaimStatus(RentalCheck.DECIDED);
        c.setDecidedPaise(keepPaise);
        c.setDecidedNote(why);
        c.setDecidedBy(adminId);
        c.setDecidedAt(OffsetDateTime.now());
        checks.save(c);
        settle(b, c, keepPaise);
        log.info("Damage claim on {} decided by admin {}: {} of {} paise", b.getBookingRef(), adminId, keepPaise, c.getClaimPaise());
        return view(bookingId, Side.ADMIN);
    }

    @Transactional(readOnly = true)
    public List<Row> claims() {
        List<RentalCheck> all = checks.findByClaimStatusIsNotNullOrderByClaimedAtDesc();
        Map<UUID, EventBooking> byId = bookings.findAllById(all.stream().map(RentalCheck::getEventBookingId).toList()).stream()
                .collect(Collectors.toMap(EventBooking::getId, b -> b));
        return all.stream().filter(c -> byId.containsKey(c.getEventBookingId())).map(c -> {
            EventBooking b = byId.get(c.getEventBookingId());
            return new Row(b.getId(), b.getBookingRef(), b.getCustomerName(), nameOf(vendor(b)), DepositService.depositOf(b), c.getClaimPaise(),
                    c.getClaimStatus(), c.getClaimedAt(), c.getAnswerBy(), c.getDecidedPaise());
        }).toList();
    }

    @Scheduled(fixedDelayString = "${services.deposit.check-ms:1800000}", initialDelay = 300000)
    public void closeUnanswered() {
        for (RentalCheck c : checks.findByClaimStatusAndAnswerByBefore(RentalCheck.WAITING, OffsetDateTime.now())) {
            if (checks.closeUnanswered(c.getEventBookingId()) == 0) continue;
            bookings.findById(c.getEventBookingId()).ifPresent(b -> tell(b, c, "DAMAGE_REVIEW", Map.of("disputed", false)));
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private void settle(EventBooking b, RentalCheck c, long keep) {
        deposits.settleClaim(b, keep, summary(lines(c)));
        tell(b, c, "DAMAGE_RESULT", Map.of("keptPaise", keep));
    }

    private EventBooking rental(UUID id) {
        return bookings.findById(id).filter(RentalCheckService::isRental).orElseThrow(() -> new NoSuchElementException("Rental not found"));
    }

    private RentalCheck open(EventBooking b) {
        return checks.findById(b.getId()).filter(c -> openClaim(b, c))
                .orElseThrow(() -> new IllegalStateException("There is no open damage claim on this booking"));
    }

    static String summary(List<ClaimLine> lines) {
        String s = lines.stream().map(l -> l.label() + " " + l.kind().toLowerCase(Locale.ROOT).replace('_', ' ') + ": " + l.note())
                .collect(Collectors.joining("; "));
        return s.length() > 500 ? s.substring(0, 500) : s;
    }

    /** Whoever has the job now, also when they have no login. */
    private Optional<PartnerVendor> vendor(EventBooking b) {
        return assignments.findByEventBookingIdOrderByCreatedAtDesc(b.getId()).stream()
                .filter(a -> a.getStatus() != VendorAssignmentStatus.CANCELLED).findFirst().flatMap(a -> vendors.findById(a.getVendorId()));
    }

    private static String nameOf(Optional<PartnerVendor> v) {
        return v.map(PartnerVendor::getBusinessName).orElse("The vendor");
    }

    /** Through the reminder topic: in-app and email for the customer and vendor, email for our team. */
    private void tell(EventBooking b, RentalCheck c, String kind, Map<String, Object> more) {
        Map<String, Object> m = new LinkedHashMap<>(more);
        m.put("kind", kind);
        m.put("bookingId", b.getId().toString());
        m.put("bookingRef", b.getBookingRef());
        Optional<PartnerVendor> vendor = vendor(b);
        m.put("partnerName", nameOf(vendor));
        if (b.getCustomerId() != null && "DAMAGE_CLAIM".equals(kind)) m.put("customerId", b.getCustomerId().toString());
        if ("DAMAGE_RESULT".equals(kind)) vendor.map(PartnerVendor::getUserId).ifPresent(u -> m.put("partnerId", u.toString()));
        m.put("depositPaise", DepositService.depositOf(b));
        m.put("claimPaise", c.getClaimPaise());
        m.put("deadline", c.getAnswerBy().atZoneSameInstant(IST).format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)));
        String json = write(m);
        Runnable send = () -> {
            try {
                kafka.send("event.booking.reminder", b.getId().toString(), json);
            } catch (Exception e) {
                log.warn("{} notice for {} not sent: {}", kind, b.getBookingRef(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { send.run(); }
            });
        } else {
            send.run();
        }
    }

    private static List<ClaimLine> lines(RentalCheck c) {
        try {
            return JSON.readValue(c.getClaimLines(), new TypeReference<List<ClaimLine>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String write(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(String s, int max) {
        String t = s == null ? "" : s.replaceAll("[\\p{Cntrl}&&[^\n]]", " ").trim();
        return t.isEmpty() ? null : t.length() > max ? t.substring(0, max) : t;
    }
}
