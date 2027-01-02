package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.privacy.ContactAccess;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * The private job page for a vendor, opened without a login. The secret token in the link is the
 * only key, so it gives access to one assignment and dies when that is replaced, delivered or closed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VendorJobLinkService {

    static final int MAX_CODE_ATTEMPTS = 5;
    static final int MAX_REASON = 300;
    /** The customer's map says "on the way" as soon as a location arrives, so not days before the job. */
    static final int SHARE_HOURS_BEFORE = 6;
    /** A job nobody closed must not show the customer's address forever. */
    static final int OPEN_DAYS_AFTER = 3;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final SecureRandom RNG = new SecureRandom();

    private final EventBookingVendorRepository assignmentRepo;
    private final EventBookingRepository bookingRepo;
    private final PartnerVendorRepository vendorRepo;
    private final ContactAccess contact;
    private final VendorAssignmentNotifier notifier;
    private final CookHomeJobs homeJobs;

    @Value("${safar.web-url:https://bhramankaro.com}")
    private String webUrl;

    public record JobLink(String url, String phone, String message) {}

    public record JobView(String bookingRef, String vendorName, String serviceType, String eventType,
                          LocalDate date, String time, Integer durationHours, Integer guestCount,
                          String customerName, String customerPhone, String address, String city, String pincode,
                          String specialRequests, Long payoutPaise, boolean started, boolean canStart,
                          boolean canShare, OffsetDateTime shareFrom, OffsetDateTime locationUpdatedAt, boolean rental,
                          boolean accepted, boolean canAnswer, boolean canFinish) {}

    /** Carries its own status, so the page can show the reason. */
    public static class JobLinkException extends RuntimeException {
        private final HttpStatus status;
        public JobLinkException(HttpStatus status, String message) { super(message); this.status = status; }
        public HttpStatus status() { return status; }
    }

    /** {@code home}: a cook-at-home booking. Then {@code booking} is a copy, and changes go through {@link CookHomeJobs}. */
    private record Job(EventBookingVendor assignment, EventBooking booking, boolean home) {}

    // ── Admin ─────────────────────────────────────────────────

    /** The link and a ready WhatsApp message. The same link comes back when asked again. */
    @Transactional
    public JobLink linkFor(UUID bookingId, UUID assignmentId) {
        EventBookingVendor a = assignmentRepo.findById(assignmentId)
                .filter(x -> bookingId.equals(x.getEventBookingId()))
                .orElseThrow(() -> new JobLinkException(HttpStatus.NOT_FOUND, "Assignment not found"));
        EventBooking b = bookingRepo.findById(bookingId).or(() -> homeJobs.asEvent(bookingId))
                .orElseThrow(() -> new JobLinkException(HttpStatus.NOT_FOUND, "Booking not found"));
        PartnerVendor v = vendorRepo.findById(a.getVendorId())
                .orElseThrow(() -> new JobLinkException(HttpStatus.NOT_FOUND, "Vendor not found"));
        return linkFor(a, b, v).orElseThrow(() -> new JobLinkException(HttpStatus.CONFLICT, "This job is already closed"));
    }

    /** Empty when the job is already closed, for example a past booking assigned afterwards for the records. */
    @Transactional
    public Optional<JobLink> linkFor(EventBookingVendor a, EventBooking b, PartnerVendor v) {
        if (!isOpen(a, b, ZonedDateTime.now(INDIA))) return Optional.empty();
        if (a.getJobToken() == null) {
            byte[] raw = new byte[18];
            RNG.nextBytes(raw);   // 24 characters: fits one variable of an Indian (DLT) SMS template
            a.setJobToken(Base64.getUrlEncoder().withoutPadding().encodeToString(raw));
            assignmentRepo.save(a);
        }
        String url = webUrl + "/job/" + a.getJobToken();
        String phone = v.getWhatsapp() != null && !v.getWhatsapp().isBlank() ? v.getWhatsapp() : v.getPhone();
        return Optional.of(new JobLink(url, phone, message(b, v, url)));
    }

    /** No address or phone in the message: those stay behind the link. */
    static String message(EventBooking b, PartnerVendor v, String url) {
        String name = v.getOwnerName() != null && !v.getOwnerName().isBlank() ? v.getOwnerName() : v.getBusinessName();
        String when = b.getEventDate() == null ? ""
                : b.getEventDate().format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
                  + (b.getEventTime() == null || b.getEventTime().isBlank() ? ""
                     : ", " + BookingTime.parse(b.getEventTime()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)));
        return "नमस्ते " + name + " जी,\n"
                + "BhramanKaro पर आपके लिए काम है / You have a job from BhramanKaro.\n\n"
                + "Booking: " + b.getBookingRef() + "\n"
                + (when.isEmpty() ? "" : "Date: " + when + "\n")
                + (b.getCity() == null || b.getCity().isBlank() ? "" : "Place: " + b.getCity() + "\n")
                + "\nकृपया यह लिंक खोलकर बताएँ कि आप आ रहे हैं या नहीं। पता भी यहीं है / Please open this link and tell us if you can do it. The address is there too:\n"
                + url + "\n\n"
                + "यह लिंक सिर्फ़ आपके लिए है, किसी को न भेजें / This link is only for you, please don't forward it.";
    }

    // ── Vendor, with the link ─────────────────────────────────

    @Transactional(readOnly = true)
    public JobView view(String token) {
        return view(open(token));
    }

    /** "Yes, I'll do it". Pressing twice is fine. */
    @Transactional
    public JobView accept(String token) {
        Job job = answerable(token);
        if (assignmentRepo.accept(job.assignment().getId(), OffsetDateTime.now()) == 1) {
            if (job.home()) homeJobs.accepted(job.booking().getId());
            log.info("Vendor accepted booking {} through the job link", job.booking().getBookingRef());
        }
        return view(open(token));   // read again: our team may just have given the job to someone else
    }

    /** "I can't do it", also after a yes. The link closes and our team is told to find someone else. */
    @Transactional
    public void decline(String token, String reason) {
        String why = reason == null ? "" : reason.strip();
        if (why.isEmpty()) throw new JobLinkException(HttpStatus.BAD_REQUEST, "कारण बताएँ / Please tell us why");
        if (why.length() > MAX_REASON) why = why.substring(0, MAX_REASON);
        Job job = answerable(token);
        boolean hadAccepted = job.assignment().getStatus() == VendorAssignmentStatus.CONFIRMED;
        if (assignmentRepo.decline(job.assignment().getId(), "Vendor can't do it: " + why, OffsetDateTime.now()) == 0) {
            throw new JobLinkException(HttpStatus.NOT_FOUND, "This job link is closed");
        }
        log.info("Vendor declined booking {} through the job link", job.booking().getBookingRef());
        PartnerVendor vendor = vendorRepo.findById(job.assignment().getVendorId()).orElse(null);
        if (job.home()) homeJobs.release(job.booking().getId());
        else if (CookVendorService.removeCook(job.booking(), vendor)) bookingRepo.save(job.booking());
        notifier.publishDeclined(vendor, job.booking(), why, hadAccepted);
    }

    private Job answerable(String token) {
        Job job = open(token);
        if (!canAnswer(job, LocalDate.now(INDIA))) {
            throw new JobLinkException(HttpStatus.CONFLICT, "इस काम के लिए BhramanKaro को कॉल करें। / Please call BhramanKaro about this job.");
        }
        return job;
    }

    @Transactional
    public JobView updateLocation(String token, double lat, double lng) {
        Job job = open(token);
        if (!(lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180) || (lat == 0 && lng == 0)) {
            throw new JobLinkException(HttpStatus.BAD_REQUEST, "This location can't be used");
        }
        if (!canShare(job.booking(), ZonedDateTime.now(INDIA))) {
            throw new JobLinkException(HttpStatus.CONFLICT, "You can share your location from "
                    + SHARE_HOURS_BEFORE + " hours before the job");
        }
        EventBooking b = job.booking();
        b.setChefLat(lat);
        b.setChefLng(lng);
        b.setEtaMinutes(null);
        b.setLocationUpdatedAt(OffsetDateTime.now());
        if (job.home()) homeJobs.location(b.getId(), lat, lng);
        else bookingRepo.save(b);
        return view(job);
    }

    /** Wrong codes are counted, so the count must be saved although an error goes back. */
    @Transactional(noRollbackFor = JobLinkException.class)
    public JobView start(String token, String code) {
        Job job = open(token);
        EventBooking b = job.booking();
        if (b.getJobStartedAt() != null) return view(job);
        if (!canStart(b, ZonedDateTime.now(INDIA))) {
            throw new JobLinkException(HttpStatus.CONFLICT, "You can start the job from " + SHARE_HOURS_BEFORE + " hours before its time");
        }
        if (assignmentRepo.useCodeAttempt(job.assignment().getId(), MAX_CODE_ATTEMPTS) == 0) {
            throw new JobLinkException(HttpStatus.TOO_MANY_REQUESTS, "Too many wrong codes. Please call BhramanKaro.");
        }
        if (b.getStartJobOtp() == null || code == null || !MessageDigest.isEqual(
                b.getStartJobOtp().getBytes(StandardCharsets.UTF_8), code.trim().getBytes(StandardCharsets.UTF_8))) {
            throw new JobLinkException(HttpStatus.BAD_REQUEST, "Wrong code. Ask the customer for the start code.");
        }
        b.setStatus(EventBookingStatus.IN_PROGRESS);
        b.setJobStartedAt(OffsetDateTime.now());
        if (job.home()) homeJobs.started(b.getId());
        else bookingRepo.save(b);
        log.info("Booking {} started through the job link of assignment {}", b.getBookingRef(), job.assignment().getId());
        return view(job);
    }

    /** Rented appliances: the booking whose photos and return this link may record. */
    @Transactional(readOnly = true)
    public UUID rentalBooking(String token) {
        EventBooking b = open(token).booking();
        if (!RentalCheckService.isRental(b)) throw new JobLinkException(HttpStatus.NOT_FOUND, "This job has no rented items");
        return b.getId();
    }

    /** A job the vendor may close with this link. {@code home}: a cook-at-home booking. */
    public record Finishable(UUID bookingId, boolean home) {}

    /** "The job is done": checks the link. {@link JobCompletion} closes the booking. */
    @Transactional(readOnly = true)
    public Finishable finishable(String token) {
        Job job = open(token);
        if (!canFinish(job.booking(), LocalDate.now(INDIA))) {
            throw new JobLinkException(HttpStatus.CONFLICT, "यह काम अभी बंद नहीं हो सकता। BhramanKaro को कॉल करें। / This job can't be closed yet. Please call BhramanKaro.");
        }
        return new Finishable(job.booking().getId(), job.home());
    }

    // ── Rules ─────────────────────────────────────────────────

    private Job open(String token) {
        EventBookingVendor a = token == null || token.length() < 20 ? null : assignmentRepo.findByJobToken(token).orElse(null);
        EventBooking event = a == null ? null : bookingRepo.findById(a.getEventBookingId()).orElse(null);
        EventBooking b = a == null || event != null ? event : homeJobs.asEvent(a.getEventBookingId()).orElse(null);
        // One answer for unknown and closed links: nothing to learn by trying.
        if (b == null || !isOpen(a, b, ZonedDateTime.now(INDIA))) {
            throw new JobLinkException(HttpStatus.NOT_FOUND, "This job link is closed");
        }
        return new Job(a, b, event == null);
    }

    static boolean isOpen(EventBookingVendor a, EventBooking b, ZonedDateTime now) {
        // A rental isn't over until its deposit is settled: the vendor still has to confirm the return.
        if (a.getStatus() != VendorAssignmentStatus.CANCELLED && b.getStatus() != EventBookingStatus.CANCELLED
                && (DepositService.HELD.equals(b.getDepositStatus()) || DepositService.CLAIMED.equals(b.getDepositStatus()))) return true;
        if (a.getStatus() != VendorAssignmentStatus.ASSIGNED && a.getStatus() != VendorAssignmentStatus.CONFIRMED) return false;
        if (b.getStatus() == EventBookingStatus.CANCELLED || b.getStatus() == EventBookingStatus.COMPLETED) return false;
        if (b.getEventDate() == null) return true;
        int hours = b.getDurationHours() == null ? 0 : b.getDurationHours();
        return now.isBefore(startOf(b).plusHours(hours).plusDays(OPEN_DAYS_AFTER));
    }

    /** Only jobs our team gave out: an order on the vendor's own page has its own accept step and refund. */
    private static boolean canAnswer(Job job, LocalDate today) {
        EventBookingVendor a = job.assignment();
        EventBooking b = job.booking();
        return EventBookingVendor.SOURCE_ADMIN.equals(a.getSource())
                && (a.getStatus() == VendorAssignmentStatus.ASSIGNED || a.getStatus() == VendorAssignmentStatus.CONFIRMED)
                && b.getJobStartedAt() == null && b.getStatus() != EventBookingStatus.IN_PROGRESS
                && b.getStatus() != EventBookingStatus.COMPLETED && b.getStatus() != EventBookingStatus.CANCELLED
                && (b.getEventDate() == null || !b.getEventDate().isBefore(today));
    }

    /** Only a started job. A rental with a deposit closes by itself after the return; a driver first enters the final bill. */
    static boolean canFinish(EventBooking b, LocalDate today) {
        return b.getStatus() == EventBookingStatus.IN_PROGRESS
                && DepositService.depositOf(b) == 0
                && !DriverBookingService.needsSettlement(b.getMenuDescription())
                && !("MONTHLY_COOK".equals(b.getEventType()) && b.getEventDate() != null
                     && today.isBefore(b.getEventDate().plusDays(CookHomeJobs.MONTH_DONE_AFTER_DAYS)));
    }

    static boolean canShare(EventBooking b, ZonedDateTime now) {
        boolean live = b.getStatus() == EventBookingStatus.CONFIRMED || b.getStatus() == EventBookingStatus.ADVANCE_PAID
                || b.getStatus() == EventBookingStatus.IN_PROGRESS;
        return live && (b.getEventDate() == null || !now.isBefore(startOf(b).minusHours(SHARE_HOURS_BEFORE)));
    }

    /** Not days before: a started job gets no more reminders and no longer asks for the location. */
    static boolean canStart(EventBooking b, ZonedDateTime now) {
        return b.getJobStartedAt() == null && canShare(b, now);
    }

    private static ZonedDateTime startOf(EventBooking b) {
        return b.getEventDate().atTime(BookingTime.parse(b.getEventTime())).atZone(INDIA);
    }

    private JobView view(Job job) {
        PartnerVendor v = vendorRepo.findById(job.assignment().getVendorId()).orElse(null);
        if (job.home() && ContactAccess.isOpen(job.booking())) {
            job.booking().setCustomerPhone(homeJobs.customerPhone(job.booking().getCustomerId()));
        }
        // The usual contact rule: phone and address only once a payment is recorded.
        EventBooking b = contact.partnerView(job.booking());
        return new JobView(b.getBookingRef(), v == null ? null : v.getBusinessName(),
                v == null ? null : v.getServiceType().name(), b.getEventType(),
                b.getEventDate(), b.getEventTime(), b.getDurationHours(), b.getGuestCount(),
                b.getCustomerName(), b.getCustomerPhone(), b.getVenueAddress(), b.getCity(), b.getPincode(),
                b.getSpecialRequests(), job.assignment().getPayoutPaise(),
                b.getJobStartedAt() != null, canStart(b, ZonedDateTime.now(INDIA)), canShare(b, ZonedDateTime.now(INDIA)),
                b.getEventDate() == null ? null : startOf(b).minusHours(SHARE_HOURS_BEFORE).toOffsetDateTime(),
                b.getLocationUpdatedAt(), RentalCheckService.isRental(b),
                job.assignment().getStatus() == VendorAssignmentStatus.CONFIRMED, canAnswer(job, LocalDate.now(INDIA)),
                canFinish(job.booking(), LocalDate.now(INDIA)));
    }
}
