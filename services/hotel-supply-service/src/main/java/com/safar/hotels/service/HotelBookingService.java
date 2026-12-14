package com.safar.hotels.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.dto.HotelDtos.*;
import com.safar.hotels.entity.HotelBooking;
import com.safar.hotels.entity.HotelBookingStatus;
import com.safar.hotels.repository.HotelBookingRepository;
import com.safar.hotels.supplier.HotelSupplierException;
import com.safar.hotels.supplier.HotelSupplierRegistry;
import com.safar.hotels.supplier.HotelSupplyAdapter;
import com.safar.hotels.supplier.model.SupplierModels.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static com.safar.hotels.entity.HotelBookingStatus.*;

/**
 * Prebook → pay → book → cancel/refund. See docs/architecture-hotel-supply-liteapi.md §6.
 *
 * No method here is @Transactional on purpose: supplier calls are slow and must not hold a
 * DB transaction. Each {@code saveAndFlush} is its own short transaction, and the entity's
 * {@code @Version} stops two concurrent confirm-payment calls from both booking.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HotelBookingService {

    /** A Razorpay checkout left open longer than this is abandoned. */
    static final Duration PAYMENT_WINDOW = Duration.ofHours(2);
    private static final String REF_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RNG = new SecureRandom();

    private final HotelBookingRepository repository;
    private final HotelSupplierRegistry registry;
    private final HotelSearchService searchService;
    private final MarkupService markupService;
    private final RazorpayService razorpay;
    private final HotelEventPublisher events;
    private final HotelsProperties props;
    private final ObjectMapper mapper;

    // ── 1. prebook ──────────────────────────────────────────────────────────

    public HotelBookingView prebook(UUID userId, PrebookRequest req) {
        searchService.requireEnabled();
        int rooms = req.rooms() == null ? 1 : req.rooms();
        int adults = req.adults() == null ? rooms : req.adults();
        HotelSearchService.validateStay(req.checkin(), req.checkout(), rooms, adults, req.childrenAges());

        HotelSupplierRegistry.ParsedOfferId parsed = HotelSupplierRegistry.parseOfferId(req.offerId());
        HotelSupplyAdapter adapter = registry.requireActive(parsed.supplier());
        PrebookResult pb = adapter.prebook(parsed.supplierOfferId());

        // Name/city/stars come from the supplier, not the client: the city and stars pick
        // the markup rule, so a client must not be able to choose them.
        String hotelName = req.hotelName();
        String city = null;
        Double stars = null;
        if (pb.supplierHotelId() != null) {
            try {
                SupplierHotelContent c = adapter.content(pb.supplierHotelId());
                if (c.name() != null) hotelName = c.name();
                city = c.city();
                stars = c.stars();
            } catch (RuntimeException e) {
                log.warn("Content lookup for {} failed; default markup applies: {}", pb.supplierHotelId(), e.getMessage());
            }
        }
        MarkupService.Quote quote = markupService.quote(parsed.supplier(), city, stars,
                pb.netPaise(), pb.suggestedSellingPaise());

        HotelBooking b = HotelBooking.builder()
                .bookingRef(newRef())
                .userId(userId)
                .supplier(parsed.supplier())
                .supplierHotelId(pb.supplierHotelId() == null ? "unknown" : pb.supplierHotelId())
                .supplierOfferId(parsed.supplierOfferId())
                .supplierPrebookId(pb.prebookId())
                .hotelName(hotelName)
                .city(city != null ? city : req.city())
                .roomName(pb.roomName())
                .boardName(pb.boardName())
                .checkin(pb.checkin() != null ? pb.checkin() : req.checkin())
                .checkout(pb.checkout() != null ? pb.checkout() : req.checkout())
                .rooms(pb.rooms() > 0 ? pb.rooms() : rooms)
                .adults(pb.adults() > 0 ? pb.adults() : adults)
                .children(pb.rooms() > 0 ? pb.children() : (req.childrenAges() == null ? 0 : req.childrenAges().size()))
                .refundable(pb.refundable())
                .cancellationPolicyJson(json(pb.cancelPenalties()))
                .netAmountPaise(quote.netPaise())
                .markupPaise(quote.markupPaise())
                .sellAmountPaise(quote.sellPaise())
                .payAtHotelPaise(pb.payAtHotelPaise())
                .status(PRICE_CHECKED)
                .priceExpiresAt(Instant.now().plus(Duration.ofMinutes(props.getPriceLockMinutes())))
                .build();
        b = repository.saveAndFlush(b);
        log.info("Hotel prebook {} {} net={} sell={} (priceChanged={})", b.getBookingRef(), b.getSupplier(),
                quote.netPaise(), quote.sellPaise(), pb.priceChanged());
        return view(b, pb.priceChanged(), pb.cancellationChanged(), pb.boardChanged());
    }

    // ── 2. payment order ───────────────────────────────────────────────────

    public PaymentOrderResponse createPaymentOrder(UUID userId, UUID bookingId, PaymentOrderRequest req) {
        HotelBooking b = owned(userId, bookingId);
        if (b.getStatus() != PRICE_CHECKED && b.getStatus() != PAYMENT_PENDING) {
            throw new IllegalStateException("Booking is " + b.getStatus() + "; it can't be paid now");
        }
        // A payment may already have gone through on the open order with its confirm call lost.
        // Never hand out a new order (or expire the booking) before checking.
        if (hasRealOrder(b)) {
            Optional<String> paid = razorpay.capturedPaymentId(b.getRazorpayOrderId());
            if (paid.isPresent()) {
                recoverPaid(b, paid.get());
                throw new IllegalStateException("This booking is already paid. Please refresh the page.");
            }
        }
        if (b.getPriceExpiresAt() != null && b.getPriceExpiresAt().isBefore(Instant.now())) {
            b.setStatus(EXPIRED);
            repository.saveAndFlush(b);
            throw new IllegalStateException("The price lock expired. Please check the price again.");
        }
        GuestInput holder = req.holder();
        if (holder.email() == null || holder.email().isBlank()) throw new IllegalArgumentException("holder email is required");
        if (holder.phone() == null || holder.phone().isBlank()) throw new IllegalArgumentException("holder phone is required");

        List<RoomGuest> guests = new ArrayList<>();
        for (int i = 0; i < b.getRooms(); i++) {
            GuestInput g = req.roomGuests() != null && i < req.roomGuests().size() ? req.roomGuests().get(i) : holder;
            guests.add(new RoomGuest(i + 1, g.firstName().trim(), g.lastName().trim(),
                    g.email() == null || g.email().isBlank() ? holder.email() : g.email()));
        }
        b.setHolderJson(json(new Guest(holder.firstName().trim(), holder.lastName().trim(),
                holder.email().trim(), holder.phone().trim())));
        b.setGuestsJson(json(guests));

        boolean sandbox;
        String orderId;
        if (b.getStatus() == PAYMENT_PENDING && b.getRazorpayOrderId() != null
                && !b.getRazorpayOrderId().startsWith("sandbox_") && razorpay.isConfigured()) {
            // Reuse the open order: Razorpay won't take a second payment on an order that is
            // already paid, so a retry after a lost confirm-payment call can't charge twice.
            orderId = b.getRazorpayOrderId();
            sandbox = false;
        } else if (razorpay.isConfigured()) {
            orderId = razorpay.createOrder(b.getSellAmountPaise(), b.getBookingRef());
            sandbox = false;
        } else if (props.getPayment().isSandboxConfirm()) {
            orderId = "sandbox_" + b.getBookingRef();
            sandbox = true;
        } else {
            throw new IllegalStateException("Payments are not configured");
        }
        b.setRazorpayOrderId(orderId);
        b.setStatus(PAYMENT_PENDING);
        b = repository.saveAndFlush(b);
        return new PaymentOrderResponse(b.getId(), b.getBookingRef(), orderId,
                sandbox ? null : razorpay.getKeyId(), b.getSellAmountPaise(), b.getCurrency(), sandbox);
    }

    // ── 3. confirm payment → book at supplier ──────────────────────────────

    public HotelBookingView confirmPayment(UUID userId, UUID bookingId, ConfirmPaymentRequest req) {
        HotelBooking b = owned(userId, bookingId);
        if (b.getStatus() == CONFIRMED) return view(b);           // idempotent retry from the client
        // EXPIRED is allowed: the guest may have paid at Razorpay just after the lock lapsed.
        if ((b.getStatus() != PAYMENT_PENDING && b.getStatus() != EXPIRED) || b.getRazorpayOrderId() == null) {
            throw new IllegalStateException("Booking is " + b.getStatus() + "; payment can't be confirmed");
        }

        String paymentId;
        if (b.getRazorpayOrderId().startsWith("sandbox_")) {
            if (!props.getPayment().isSandboxConfirm() || razorpay.isConfigured()) {
                throw new IllegalStateException("Sandbox payment is not allowed");
            }
            paymentId = "sandbox_pay_" + b.getBookingRef();
        } else {
            if (req == null || !b.getRazorpayOrderId().equals(req.razorpayOrderId())) {
                throw new IllegalArgumentException("Payment order does not match this booking");
            }
            if (!razorpay.verifyPaymentSignature(req.razorpayOrderId(), req.razorpayPaymentId(), req.razorpaySignature())) {
                throw new IllegalArgumentException("Payment signature is invalid");
            }
            paymentId = req.razorpayPaymentId();
        }

        b.setRazorpayPaymentId(paymentId);
        b.setStatus(PAID);
        b = repository.saveAndFlush(b);   // @Version: a concurrent confirm fails here with 409

        return view(bookAtSupplier(b));
    }

    /**
     * Guest-triggered recovery: if the open Razorpay order was paid but confirm-payment never
     * arrived, record the payment and book at the supplier. No-op (returns the current state)
     * when there is nothing to recover.
     */
    public HotelBookingView checkPayment(UUID userId, UUID bookingId) {
        HotelBooking b = owned(userId, bookingId);
        if ((b.getStatus() == PAYMENT_PENDING || b.getStatus() == EXPIRED) && hasRealOrder(b) && razorpay.isConfigured()) {
            Optional<String> paid = razorpay.capturedPaymentId(b.getRazorpayOrderId());
            if (paid.isPresent()) b = recoverPaid(b, paid.get());
        }
        return view(b);
    }

    private static boolean hasRealOrder(HotelBooking b) {
        return b.getRazorpayOrderId() != null && !b.getRazorpayOrderId().startsWith("sandbox_")
                && b.getRazorpayPaymentId() == null;
    }

    /** A captured payment we hadn't recorded: mark PAID and finish the booking. */
    HotelBooking recoverPaid(HotelBooking b, String paymentId) {
        log.warn("Hotel {}: recovered captured payment {} whose confirm call never arrived", b.getBookingRef(), paymentId);
        b.setRazorpayPaymentId(paymentId);
        b.setStatus(PAID);
        b = repository.saveAndFlush(b);
        return bookAtSupplier(b);
    }

    /**
     * Book a PAID booking at the supplier. Money rule: refund ONLY when we know nothing was
     * booked. If the supplier's answer is unknown (timeout, 5xx) we look the booking up by our
     * booking id; if that is also unclear, the booking stays PAID for an admin retry (which is
     * idempotent on the same clientReference).
     */
    HotelBooking bookAtSupplier(HotelBooking b) {
        HotelSupplyAdapter adapter;
        Guest holder;
        List<RoomGuest> guests;
        try {
            adapter = registry.requireActive(b.getSupplier());
            holder = mapper.readValue(b.getHolderJson(), Guest.class);
            guests = mapper.readValue(b.getGuestsJson(), new TypeReference<>() {});
        } catch (Exception e) {
            // Nothing was sent to the supplier, so nothing can have been booked.
            return failAndRefund(b, "Could not start supplier booking: " + e.getMessage());
        }

        SupplierBookingResult r;
        try {
            r = adapter.book(new SupplierBookRequest(b.getSupplierPrebookId(), b.getId().toString(), holder, guests));
        } catch (HotelSupplierException e) {
            if (e.isDefinite()) return failAndRefund(b, e.getMessage());
            Optional<SupplierBookingResult> found = Optional.empty();
            try {
                found = adapter.findBooking(b.getId().toString());
            } catch (RuntimeException lookup) {
                log.warn("Hotel {}: lookup after unclear booking failed: {}", b.getBookingRef(), lookup.getMessage());
            }
            if (found.isPresent() && "CONFIRMED".equalsIgnoreCase(found.get().status())) {
                r = found.get();
            } else {
                return leavePaidForAdmin(b, "Supplier result unclear: " + e.getMessage());
            }
        } catch (RuntimeException e) {
            return leavePaidForAdmin(b, "Supplier result unclear: " + e.getMessage());
        }

        // The supplier has booked (and charged). From here on, never refund automatically:
        // if saving fails the booking stays PAID and an admin retry re-fetches it.
        b.setSupplierBookingId(r.supplierBookingId());
        b.setHotelConfirmationCode(r.hotelConfirmationCode());
        if (r.chargedPaise() > 0 && r.chargedPaise() != b.getNetAmountPaise()) {
            log.warn("Hotel {} supplier charged {} but net was {}", b.getBookingRef(), r.chargedPaise(), b.getNetAmountPaise());
            b.setNetAmountPaise(r.chargedPaise());
            b.setMarkupPaise(b.getSellAmountPaise() - r.chargedPaise());
        }
        b.setStatus(CONFIRMED);
        b.setConfirmedAt(Instant.now());
        b.setFailureReason(null);
        b = repository.saveAndFlush(b);
        log.info("Hotel booking {} CONFIRMED at {} ({})", b.getBookingRef(), b.getSupplier(), r.supplierBookingId());
        events.confirmed(b);
        return b;
    }

    private HotelBooking failAndRefund(HotelBooking b, String reason) {
        log.error("Hotel booking {} declined by supplier after payment: {}", b.getBookingRef(), reason);
        b.setStatus(FAILED);
        b.setFailureReason(truncate(reason));
        b = repository.saveAndFlush(b);
        return refundFailed(b);
    }

    private HotelBooking leavePaidForAdmin(HotelBooking b, String reason) {
        log.error("Hotel booking {} NEEDS ADMIN: paid, supplier outcome unknown: {}", b.getBookingRef(), reason);
        b.setFailureReason(truncate(reason));
        return repository.saveAndFlush(b);
    }

    /** Full refund of a booking the supplier never confirmed. Leaves FAILED if the refund call fails. */
    public HotelBooking refundFailed(HotelBooking b) {
        if (b.getStatus() != FAILED) throw new IllegalStateException("Only FAILED bookings are auto-refunded");
        try {
            b.setRefundId(issueRefund(b, b.getSellAmountPaise()));
            b.setRefundAmountPaise(b.getSellAmountPaise());
            b.setStatus(REFUNDED);
        } catch (Exception e) {
            log.error("Refund for failed hotel booking {} failed; needs admin retry: {}", b.getBookingRef(), e.getMessage());
            b.setFailureReason(truncate(b.getFailureReason() + " | refund failed: " + e.getMessage()));
        }
        return repository.saveAndFlush(b);
    }

    // ── 4. cancel ──────────────────────────────────────────────────────────

    public HotelBookingView cancel(UUID userId, UUID bookingId) {
        HotelBooking b = owned(userId, bookingId);
        if (b.getStatus() == PRICE_CHECKED || b.getStatus() == PAYMENT_PENDING) {
            b.setStatus(EXPIRED);                     // nothing paid, nothing booked
            b.setCancelledAt(Instant.now());
            return view(repository.saveAndFlush(b));
        }
        if (b.getStatus() != CONFIRMED) throw new IllegalStateException("Booking is " + b.getStatus() + "; it can't be cancelled");
        if (b.getCheckin().isBefore(LocalDate.now())) {
            throw new IllegalStateException("The stay has already started");
        }

        HotelSupplyAdapter adapter = registry.get(b.getSupplier());
        SupplierCancelResult r;
        try {
            r = adapter.cancel(b.getSupplierBookingId());
        } catch (HotelSupplierException e) {
            if (e.getHttpStatus() != null && e.isDefinite()) {
                throw new IllegalStateException("The hotel did not accept the cancellation. Please try again later.");
            }
            // No clear answer: the cancel may have gone through. Re-read the booking.
            Optional<SupplierBookingResult> now = Optional.empty();
            try {
                now = adapter.getBooking(b.getSupplierBookingId());
            } catch (RuntimeException lookup) {
                log.warn("Hotel {}: status check after unclear cancel failed: {}", b.getBookingRef(), lookup.getMessage());
            }
            boolean cancelledThere = now.map(x -> x.status() != null && x.status().toUpperCase(Locale.ROOT).startsWith("CANCEL")).orElse(false);
            if (!cancelledThere) {
                throw new IllegalStateException("We couldn't confirm the cancellation with the hotel. Please try again in a few minutes.");
            }
            // Cancelled at the supplier but the fee is unknown: record it, no automatic refund.
            b.setStatus(CANCELLED);
            b.setCancelledAt(Instant.now());
            b.setFailureReason("Cancelled at supplier; fee unknown (reply lost). Admin to check the supplier fee and refund.");
            b = repository.saveAndFlush(b);
            events.cancelled(b);
            return view(b);
        }
        if (!r.cancelled()) {
            throw new IllegalStateException("The hotel did not accept the cancellation (" + r.status() + ")");
        }
        long fee = Math.max(0, r.cancellationFeePaise());
        b.setSupplierCancelFeePaise(fee);
        b.setRefundDuePaise(cancelRefund(b, fee));
        b.setStatus(CANCELLED);
        b.setCancelledAt(Instant.now());
        b = repository.saveAndFlush(b);           // record the supplier cancel (and what we owe) before moving money
        b = payRefundDue(b);
        events.cancelled(b);
        return view(b);
    }

    /**
     * What the guest gets back. Free cancellation → everything. A partial supplier fee → the guest
     * loses exactly that fee (the amount shown in the policy), so we give up our markup. Supplier
     * kept everything (non-refundable) → nothing.
     */
    static long cancelRefund(HotelBooking b, long feePaise) {
        if (feePaise <= 0) return b.getSellAmountPaise();
        if (feePaise >= b.getNetAmountPaise()) return 0;
        return Math.max(0, b.getSellAmountPaise() - feePaise);
    }

    /** Pay {@code refundDuePaise} if not yet paid. On failure the booking keeps it for an admin retry. */
    private HotelBooking payRefundDue(HotelBooking b) {
        long due = b.getRefundDuePaise() == null ? 0 : b.getRefundDuePaise();
        if (b.getRefundId() != null) return b;
        if (due <= 0) {
            b.setRefundAmountPaise(0L);
            return repository.saveAndFlush(b);
        }
        try {
            b.setRefundId(issueRefund(b, due));
            b.setRefundAmountPaise(due);
            b.setFailureReason(null);
        } catch (Exception e) {
            log.error("Refund for cancelled hotel booking {} failed; needs admin retry: {}", b.getBookingRef(), e.getMessage());
            b.setFailureReason(truncate("refund of " + due + " paise failed: " + e.getMessage()));
        }
        return repository.saveAndFlush(b);
    }

    private String issueRefund(HotelBooking b, long amountPaise) {
        String paymentId = b.getRazorpayPaymentId();
        if (paymentId == null) throw new IllegalStateException("no payment to refund");
        if (paymentId.startsWith("sandbox_")) return "sandbox_rfnd_" + b.getBookingRef();
        return razorpay.refund(paymentId, amountPaise, b.getBookingRef());
    }

    // ── admin recovery ─────────────────────────────────────────────────────

    /**
     * Admin: finish a booking stuck in PAID (e.g. the service restarted mid-booking) or retry
     * the refund of a FAILED one. Supplier booking is idempotent on our booking id, so a PAID
     * retry never books twice.
     */
    public HotelBooking adminRetry(UUID bookingId) {
        HotelBooking b = repository.findById(bookingId)
                .orElseThrow(() -> new NoSuchElementException("Hotel booking not found"));
        return switch (b.getStatus()) {
            case PAID -> bookAtSupplier(b);
            case FAILED -> refundFailed(b);
            case CANCELLED -> {
                if (b.getRefundId() == null && b.getRefundDuePaise() != null && b.getRefundDuePaise() > 0) yield payRefundDue(b);
                throw new IllegalStateException(b.getRefundDuePaise() == null
                        ? "Refund amount unknown: check the supplier's cancellation fee and refund from Razorpay"
                        : "Refund already done");
            }
            case PAYMENT_PENDING, EXPIRED -> {
                if (!hasRealOrder(b) || !razorpay.isConfigured()) throw new IllegalStateException("No payment to recover");
                String pid = razorpay.capturedPaymentId(b.getRazorpayOrderId())
                        .orElseThrow(() -> new IllegalStateException("The Razorpay order has no captured payment"));
                yield recoverPaid(b, pid);
            }
            default -> throw new IllegalStateException("Nothing to retry for a " + b.getStatus() + " booking");
        };
    }

    // ── reads ──────────────────────────────────────────────────────────────

    public HotelBookingView get(UUID userId, UUID bookingId) {
        return view(owned(userId, bookingId));
    }

    public Page<HotelBookingView> mine(UUID userId, Pageable pageable) {
        return repository.findByUserIdOrderByCreatedAtDesc(userId, pageable).map(this::view);
    }

    // ── housekeeping ───────────────────────────────────────────────────────

    /** Lapse unpaid price locks. PAYMENT_PENDING gets a longer window: the guest may be mid-checkout. */
    @Scheduled(fixedDelay = 5 * 60 * 1000L, initialDelay = 60 * 1000L)
    public void expireStale() {
        Instant now = Instant.now();
        for (HotelBooking b : repository.findByStatusInAndPriceExpiresAtBefore(List.of(PRICE_CHECKED), now)) {
            b.setStatus(EXPIRED);
            safeSave(b);
        }
        // Bookings where the guest opened Razorpay checkout: before giving up on them, ask
        // Razorpay whether the money was taken. A paid one is booked (or refunded) now.
        Instant since = now.minus(Duration.ofHours(24));
        for (HotelBooking b : repository.findByStatusInAndRazorpayOrderIdIsNotNullAndRazorpayPaymentIdIsNullAndPriceExpiresAtBetween(
                List.of(PAYMENT_PENDING, EXPIRED), since, now.minus(Duration.ofMinutes(5)))) {
            if (!hasRealOrder(b) || !razorpay.isConfigured()) continue;
            try {
                Optional<String> paid = razorpay.capturedPaymentId(b.getRazorpayOrderId());
                if (paid.isPresent()) {
                    recoverPaid(b, paid.get());
                } else if (b.getStatus() == PAYMENT_PENDING && b.getPriceExpiresAt().isBefore(now.minus(PAYMENT_WINDOW))) {
                    b.setStatus(EXPIRED);
                    safeSave(b);
                }
            } catch (Exception e) {
                log.warn("Payment recovery check for {} failed: {}", b.getBookingRef(), e.getMessage());
            }
        }
    }

    private void safeSave(HotelBooking b) {
        try {
            repository.saveAndFlush(b);
        } catch (Exception e) {
            log.debug("Skip expiring {}: {}", b.getBookingRef(), e.getMessage());   // changed concurrently
        }
    }

    // ── helpers ────────────────────────────────────────────────────────────

    private HotelBooking owned(UUID userId, UUID bookingId) {
        HotelBooking b = repository.findById(bookingId)
                .orElseThrow(() -> new NoSuchElementException("Hotel booking not found"));
        if (!b.getUserId().equals(userId)) throw new AccessDeniedException("Not your booking");
        return b;
    }

    private String newRef() {
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder sb = new StringBuilder("HB");
            for (int i = 0; i < 8; i++) sb.append(REF_CHARS.charAt(RNG.nextInt(REF_CHARS.length())));
            if (!repository.existsByBookingRef(sb.toString())) return sb.toString();
        }
        throw new IllegalStateException("Could not allocate a booking reference");
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            return null;
        }
    }

    private List<CancelPenalty> penalties(String json) {
        if (json == null) return List.of();
        try {
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > 1000 ? s.substring(0, 1000) : s;
    }

    HotelBookingView view(HotelBooking b) {
        return view(b, false, false, false);
    }

    private HotelBookingView view(HotelBooking b, boolean priceChanged, boolean cancellationChanged, boolean boardChanged) {
        return new HotelBookingView(
                b.getId(), b.getBookingRef(), b.getStatus().name(), b.getSupplier().name(), b.getSupplierHotelId(),
                b.getHotelName(), b.getCity(), b.getRoomName(), b.getBoardName(),
                b.getCheckin(), b.getCheckout(), b.getRooms(), b.getAdults(), b.getChildren(),
                b.getRefundable(), penalties(b.getCancellationPolicyJson()),
                b.getSellAmountPaise(), b.getPayAtHotelPaise() == null ? 0 : b.getPayAtHotelPaise(), b.getCurrency(),
                b.getPriceExpiresAt(), priceChanged, cancellationChanged, boardChanged,
                b.getHotelConfirmationCode(), b.getRefundAmountPaise(),
                b.getStatus() == FAILED || b.getStatus() == REFUNDED ? "The hotel could not confirm this booking" : null,
                b.getCreatedAt());
    }
}
