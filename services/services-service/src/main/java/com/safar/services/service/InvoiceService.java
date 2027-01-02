package com.safar.services.service;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.ChefBookingStatus;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class InvoiceService {

    private final ChefBookingRepository bookingRepo;
    private final EventBookingRepository eventRepo;
    private final EventBookingVendorRepository assignments;
    private final PartnerVendorRepository vendors;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Our GST number, the same setting as on stay invoices. Blank: the bill has no GSTIN line. */
    @Value("${NOTIFICATION_COMPANY_GSTIN:}")
    private String companyGstin;

    private String generateInvoiceNumber() {
        return "SINV-" + System.currentTimeMillis() / 1000 + "-" + String.format("%04d", RANDOM.nextInt(9999));
    }

    @Transactional
    public Map<String, Object> generateBookingInvoice(UUID bookingId) {
        ChefBooking b = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));

        if (b.getStatus() != ChefBookingStatus.COMPLETED && b.getStatus() != ChefBookingStatus.CONFIRMED
                && b.getStatus() != ChefBookingStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("Invoice only available for confirmed/completed bookings");
        }

        if (b.getInvoiceNumber() == null) {
            b.setInvoiceNumber(generateInvoiceNumber());
            bookingRepo.save(b);
        }

        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("invoiceNumber", b.getInvoiceNumber());
        invoice.put("type", "CHEF_BOOKING");
        invoice.put("bookingRef", b.getBookingRef());
        invoice.put("customerName", b.getCustomerName());
        invoice.put("chefName", b.getChefName());
        invoice.put("serviceDate", b.getServiceDate() != null ? b.getServiceDate().toString() : "");
        invoice.put("serviceTime", b.getServiceTime());
        invoice.put("mealType", b.getMealType() != null ? b.getMealType().name() : "");
        invoice.put("guestsCount", b.getGuestsCount());
        invoice.put("menuName", b.getMenuName());
        invoice.put("address", b.getAddress());
        invoice.put("city", b.getCity());

        // Line items
        invoice.put("subtotalPaise", b.getTotalAmountPaise());
        invoice.put("platformFeePaise", b.getPlatformFeePaise());
        invoice.put("totalPaise", b.getTotalAmountPaise());
        invoice.put("advancePaidPaise", b.getAdvanceAmountPaise());
        invoice.put("balancePaidPaise", b.getBalancePaidAt() == null || b.getBalanceAmountPaise() == null ? 0L : b.getBalanceAmountPaise());
        invoice.put("balanceDuePaise", b.getBalancePaidAt() != null ? 0L : b.getBalanceAmountPaise());
        invoice.put("paidInCashPaise", CashPayment.paidPaise(b));
        invoice.put("paymentStatus", b.getPaymentStatus());

        invoice.put("status", b.getStatus().name());
        invoice.put("createdAt", b.getCreatedAt() != null ? b.getCreatedAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) : "");
        invoice.put("company", "BhramanTech");
        invoice.put("companyAddress", "Bangalore 560087, India");
        if (companyGstin != null && !companyGstin.isBlank()) invoice.put("gstin", companyGstin.trim());

        return invoice;
    }

    /** A vendor given the job by our team is only on the assignment; the booking itself names just a cook or a vendor's own page. */
    private String providerName(EventBooking e) {
        return assignments.findFirstByEventBookingIdAndStatusNot(e.getId(), VendorAssignmentStatus.CANCELLED)
                .flatMap(a -> vendors.findById(a.getVendorId())).map(PartnerVendor::getBusinessName)
                .filter(n -> !n.isBlank()).orElse(e.getChefName());
    }

    @Transactional
    public Map<String, Object> generateEventInvoice(UUID eventId) {
        EventBooking e = eventRepo.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event not found"));

        if (e.getStatus() != EventBookingStatus.COMPLETED && e.getStatus() != EventBookingStatus.CONFIRMED
                && e.getStatus() != EventBookingStatus.ADVANCE_PAID && e.getStatus() != EventBookingStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("Invoice only available for confirmed/completed events");
        }

        if (e.getInvoiceNumber() == null) {
            e.setInvoiceNumber(generateInvoiceNumber());
            eventRepo.save(e);
        }

        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("invoiceNumber", e.getInvoiceNumber());
        invoice.put("type", "EVENT_BOOKING");
        invoice.put("bookingRef", e.getBookingRef());
        invoice.put("customerName", e.getCustomerName());
        invoice.put("chefName", providerName(e));
        invoice.put("eventType", e.getEventType());
        invoice.put("eventDate", e.getEventDate() != null ? e.getEventDate().toString() : "");
        invoice.put("eventTime", e.getEventTime());
        invoice.put("guestCount", e.getGuestCount());
        invoice.put("venueAddress", e.getVenueAddress());
        invoice.put("city", e.getCity());

        invoice.put("foodPaise", e.getTotalFoodPaise());
        invoice.put("decorationPaise", e.getDecorationPaise());
        invoice.put("cakePaise", e.getCakePaise());
        invoice.put("staffPaise", e.getStaffPaise());
        invoice.put("otherAddonsPaise", e.getOtherAddonsPaise());
        invoice.put("subtotalPaise", e.getTotalAmountPaise());
        invoice.put("platformFeePaise", e.getPlatformFeePaise());
        invoice.put("totalPaise", e.getTotalAmountPaise());
        invoice.put("advancePaidPaise", e.getAdvanceAmountPaise());
        // Included in advancePaidPaise but not in totalPaise: the invoice page shows it apart
        invoice.put("advancePaid", e.getStatus() != EventBookingStatus.CONFIRMED || CashPayment.advancePaid(e));
        invoice.put("depositPaise", e.getDepositPaise() == null ? 0L : e.getDepositPaise());
        invoice.put("depositStatus", e.getDepositStatus());
        invoice.put("depositKeptPaise", e.getDepositKeptPaise() == null ? 0L : e.getDepositKeptPaise());
        invoice.put("depositRefundPaise", e.getDepositRefundPaise() == null ? 0L : e.getDepositRefundPaise());
        invoice.put("balancePaidPaise", e.getBalancePaidAt() == null || e.getBalanceAmountPaise() == null ? 0L : e.getBalanceAmountPaise());
        invoice.put("balanceDuePaise", e.getBalancePaidAt() != null ? 0L : e.getBalanceAmountPaise());
        invoice.put("paidInCashPaise", CashPayment.paidPaise(e));

        invoice.put("status", e.getStatus().name());
        invoice.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) : "");
        invoice.put("company", "BhramanTech");
        invoice.put("companyAddress", "Bangalore 560087, India");
        if (companyGstin != null && !companyGstin.isBlank()) invoice.put("gstin", companyGstin.trim());

        return invoice;
    }
}
