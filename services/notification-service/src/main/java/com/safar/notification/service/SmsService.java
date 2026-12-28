package com.safar.notification.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

/**
 * Transactional SMS via MSG91 Flow API.
 * Used for rent reminders, payment confirmations, and other non-OTP notifications.
 * Docs: https://docs.msg91.com/reference/send-sms
 */
@Service
@Slf4j
public class SmsService {

    @Value("${msg91.auth-key:}")
    private String authKey;

    @Value("${msg91.sender-id:SAFAR}")
    private String senderId;

    @Value("${msg91.sms.rent-reminder-template-id:}")
    private String rentReminderTemplateId;

    @Value("${msg91.sms.rent-urgent-template-id:}")
    private String rentUrgentTemplateId;

    @Value("${msg91.sms.rent-advance-template-id:}")
    private String rentAdvanceTemplateId;

    @Value("${msg91.sms.rent-overdue-template-id:}")
    private String rentOverdueTemplateId;

    @Value("${msg91.sms.invoice-template-id:}")
    private String invoiceTemplateId;

    @Value("${msg91.base-url:https://control.msg91.com/api/v5}")
    private String baseUrl;

    private final RestTemplate restTemplate = new RestTemplate();

    /**
     * Send transactional SMS for PG rent advance reminder (7 days before billing).
     */
    public void sendRentAdvanceReminder(String phone, String tenantName, String amount, String billingDate) {
        if (!isConfigured(rentAdvanceTemplateId)) return;
        Map<String, String> vars = Map.of(
                "name", tenantName,
                "amount", amount,
                "date", billingDate
        );
        sendTemplateSms(phone, rentAdvanceTemplateId, vars);
        log.info("Sent rent advance SMS to {}", maskPhone(phone));
    }

    /**
     * Send transactional SMS for rent reminder (5 days before due).
     */
    public void sendRentReminder(String phone, String tenantName, String amount, String dueDate, String invoiceNumber) {
        if (!isConfigured(rentReminderTemplateId)) return;
        Map<String, String> vars = Map.of(
                "name", tenantName,
                "amount", amount,
                "date", dueDate,
                "invoice", invoiceNumber
        );
        sendTemplateSms(phone, rentReminderTemplateId, vars);
        log.info("Sent rent reminder SMS to {}", maskPhone(phone));
    }

    /**
     * Send transactional SMS for urgent rent reminder (1 day before due).
     */
    public void sendRentUrgentReminder(String phone, String tenantName, String amount, String dueDate) {
        if (!isConfigured(rentUrgentTemplateId)) return;
        Map<String, String> vars = Map.of(
                "name", tenantName,
                "amount", amount,
                "date", dueDate
        );
        sendTemplateSms(phone, rentUrgentTemplateId, vars);
        log.info("Sent rent urgent SMS to {}", maskPhone(phone));
    }

    /**
     * Send transactional SMS for overdue invoice.
     */
    public void sendRentOverdue(String phone, String tenantName, String amount, String penalty) {
        if (!isConfigured(rentOverdueTemplateId)) return;
        Map<String, String> vars = Map.of(
                "name", tenantName,
                "amount", amount,
                "penalty", penalty
        );
        sendTemplateSms(phone, rentOverdueTemplateId, vars);
        log.info("Sent rent overdue SMS to {}", maskPhone(phone));
    }

    /**
     * Send transactional SMS for new invoice generated.
     */
    public void sendInvoiceGenerated(String phone, String tenantName, String amount, String dueDate, String invoiceNumber) {
        if (!isConfigured(invoiceTemplateId)) return;
        Map<String, String> vars = Map.of(
                "name", tenantName,
                "amount", amount,
                "date", dueDate,
                "invoice", invoiceNumber
        );
        sendTemplateSms(phone, invoiceTemplateId, vars);
        log.info("Sent invoice SMS to {}", maskPhone(phone));
    }

    // ── Flight SMS ─────────────────────────────────────────────

    @Value("${msg91.sms.flight-confirmed-template-id:}")
    private String flightConfirmedTemplateId;

    @Value("${msg91.sms.flight-cancelled-template-id:}")
    private String flightCancelledTemplateId;

    @Value("${msg91.sms.flight-checkin-template-id:}")
    private String flightCheckinTemplateId;

    @Value("${msg91.sms.flight-search-abandoned-template-id:}")
    private String flightSearchAbandonedTemplateId;

    public void sendFlightConfirmation(String phone, String bookingRef, String route, String date, String flight) {
        if (!isConfigured(flightConfirmedTemplateId)) return;
        sendTemplateSms(phone, flightConfirmedTemplateId, Map.of(
                "ref", bookingRef, "route", route, "date", date, "flight", flight));
        log.info("Sent flight confirmation SMS to {}", maskPhone(phone));
    }

    public void sendFlightCancellation(String phone, String bookingRef, String route, String refund) {
        if (!isConfigured(flightCancelledTemplateId)) return;
        sendTemplateSms(phone, flightCancelledTemplateId, Map.of(
                "ref", bookingRef, "route", route, "refund", refund));
        log.info("Sent flight cancellation SMS to {}", maskPhone(phone));
    }

    public void sendFlightCheckinReminder(String phone, String bookingRef, String route, String flight) {
        if (!isConfigured(flightCheckinTemplateId)) return;
        sendTemplateSms(phone, flightCheckinTemplateId, Map.of(
                "ref", bookingRef, "route", route, "flight", flight));
        log.info("Sent flight check-in reminder SMS to {}", maskPhone(phone));
    }

    /**
     * Abandoned-search recovery SMS — fired by the FlightSearchAbandonedConsumer
     * on the 24-hr pulse only (last-chance nudge). Earlier pulses use email + WA.
     */
    public void sendFlightSearchAbandoned(String phone, String route, String date, String fareHint) {
        if (!isConfigured(flightSearchAbandonedTemplateId)) return;
        sendTemplateSms(phone, flightSearchAbandonedTemplateId, Map.of(
                "route", route, "date", date, "fare", fareHint != null ? fareHint : ""));
        log.info("Sent flight search-abandoned SMS to {}", maskPhone(phone));
    }

    // ── Services storefront booking SMS ─────────────────────────
    // DLT templates (register on the DLT portal, then MSG91 Flow; variables in ##var##):
    //   customer: "Payment of ##amount## received for booking ##ref## with ##vendor## on ##date##.
    //              Track it at bhramankaro.com/cooks/my-bookings - BhramanKaro"
    //   vendor:   "New paid booking ##ref## on ##date## for ##items##. Accept by ##deadline## at
    //              bhramankaro.com/vendor/dashboard - BhramanKaro"

    @Value("${msg91.sms.service-booking-paid-template-id:}")
    private String serviceBookingPaidTemplateId;

    @Value("${msg91.sms.vendor-new-booking-template-id:}")
    private String vendorNewBookingTemplateId;

    /** Customer: advance received for a storefront booking. */
    public void sendServiceBookingPaid(String phone, String bookingRef, String vendorName, String date, String amount) {
        if (phone == null || phone.isBlank() || !isConfigured(serviceBookingPaidTemplateId)) return;
        sendTemplateSms(phone, serviceBookingPaidTemplateId, Map.of(
                "ref", bookingRef, "vendor", truncate(vendorName, 30), "date", date, "amount", amount));
        log.info("Sent service-booking-paid SMS to {}", maskPhone(phone));
    }

    @Value("${msg91.sms.vendor-job-assigned-template-id:}")
    private String vendorJobAssignedTemplateId;

    /** Vendor: our team gave them a job. The template holds "https://bhramankaro.com/job/" in front of ##token##. */
    public void sendVendorJobAssigned(String phone, String bookingRef, String date, String token) {
        if (phone == null || phone.isBlank() || !isConfigured(vendorJobAssignedTemplateId)) return;
        sendTemplateSms(phone, vendorJobAssignedTemplateId, Map.of("ref", bookingRef, "date", date, "token", token));
        log.info("Sent vendor-job-assigned SMS to {}", maskPhone(phone));
    }

    /** Vendor: a customer paid for a booking on their storefront — accept by the deadline. */
    public void sendVendorNewBooking(String phone, String bookingRef, String date, String items, String deadline) {
        if (phone == null || phone.isBlank() || !isConfigured(vendorNewBookingTemplateId)) return;
        sendTemplateSms(phone, vendorNewBookingTemplateId, Map.of(
                "ref", bookingRef, "date", date, "items", truncate(items, 30),
                "deadline", deadline == null || deadline.isBlank() ? "soon" : deadline));
        log.info("Sent vendor-new-booking SMS to {}", maskPhone(phone));
    }

    // Request-first storefront bookings (vendor accepts + quotes, then the customer pays):
    //   vendor:   "New booking request ##ref## on ##date## for ##items##. Review and accept by ##deadline##
    //              at bhramankaro.com/vendor/dashboard - BhramanKaro"
    //   customer: "##vendor## accepted your booking ##ref##. Pay the ##amount## advance to confirm at
    //              bhramankaro.com/cooks/my-bookings - BhramanKaro"
    //   vendor:   "Advance of ##amount## received for booking ##ref## on ##date##. The booking is confirmed.
    //              Details at bhramankaro.com/vendor/dashboard - BhramanKaro"

    @Value("${msg91.sms.vendor-booking-request-template-id:}")
    private String vendorBookingRequestTemplateId;

    @Value("${msg91.sms.service-quote-ready-template-id:}")
    private String serviceQuoteReadyTemplateId;

    @Value("${msg91.sms.vendor-advance-received-template-id:}")
    private String vendorAdvanceReceivedTemplateId;

    /** Vendor: a customer sent a booking request — review the price and accept. */
    public void sendVendorBookingRequest(String phone, String bookingRef, String date, String items, String deadline) {
        if (phone == null || phone.isBlank() || !isConfigured(vendorBookingRequestTemplateId)) return;
        sendTemplateSms(phone, vendorBookingRequestTemplateId, Map.of(
                "ref", bookingRef, "date", date, "items", truncate(items, 30),
                "deadline", deadline == null || deadline.isBlank() ? "soon" : deadline));
        log.info("Sent vendor-booking-request SMS to {}", maskPhone(phone));
    }

    /** Customer: the vendor accepted the request — pay the advance (the payment link). */
    public void sendServiceQuoteReady(String phone, String vendorName, String bookingRef, String amount) {
        if (phone == null || phone.isBlank() || !isConfigured(serviceQuoteReadyTemplateId)) return;
        sendTemplateSms(phone, serviceQuoteReadyTemplateId, Map.of(
                "vendor", truncate(vendorName, 30), "ref", bookingRef, "amount", amount));
        log.info("Sent service-quote-ready SMS to {}", maskPhone(phone));
    }

    /** Vendor: the customer paid the advance on a request the vendor already accepted. */
    public void sendVendorAdvanceReceived(String phone, String bookingRef, String date, String amount) {
        if (phone == null || phone.isBlank() || !isConfigured(vendorAdvanceReceivedTemplateId)) return;
        sendTemplateSms(phone, vendorAdvanceReceivedTemplateId, Map.of(
                "amount", amount, "ref", bookingRef, "date", date));
        log.info("Sent vendor-advance-received SMS to {}", maskPhone(phone));
    }

    // Driver trips (partner rate cards, final bill from the odometer):
    //   customer: "Trip ##ref## is closed: ##km## km driven, final bill ##total##, balance due ##balance##.
    //              View or pay at bhramankaro.com/cooks/my-bookings - BhramanKaro"
    //   customer: "Refund of ##amount## for booking ##ref## has been sent to your original payment method.
    //              It can take 5-7 working days to show. - BhramanKaro"

    @Value("${msg91.sms.driver-trip-bill-template-id:}")
    private String driverTripBillTemplateId;

    @Value("${msg91.sms.refund-processed-template-id:}")
    private String refundProcessedTemplateId;

    /** Customer: the partner closed the trip with the odometer — final bill and balance due. */
    public void sendDriverTripBill(String phone, String bookingRef, String km, String total, String balance) {
        if (phone == null || phone.isBlank() || !isConfigured(driverTripBillTemplateId)) return;
        sendTemplateSms(phone, driverTripBillTemplateId, Map.of(
                "ref", bookingRef, "km", km, "total", total, "balance", balance));
        log.info("Sent driver-trip-bill SMS to {}", maskPhone(phone));
    }

    /** Customer: a refund went through to the original payment method. */
    public void sendRefundProcessed(String phone, String bookingRef, String amount) {
        if (phone == null || phone.isBlank() || !isConfigured(refundProcessedTemplateId)) return;
        sendTemplateSms(phone, refundProcessedTemplateId, Map.of("amount", amount, "ref", bookingRef));
        log.info("Sent refund-processed SMS to {}", maskPhone(phone));
    }

    /** "₹1,500" → "Rs 1,500" (keeps the SMS in the cheap GSM encoding). Names etc. are left as they are. */
    public static String smsSafe(String s) {
        if (s == null) return "";
        return s.replace("₹", "Rs ").replace("Rs  ", "Rs ").replace('×', 'x').trim();
    }

    /** DLT variables are capped (~30 chars) — keep within limits, ASCII only (unicode doubles SMS cost). */
    public static String truncate(String s, int max) {
        if (s == null) return "";
        String ascii = s.replace('×', 'x').replaceAll("[^\\x20-\\x7E]", "");
        return ascii.length() <= max ? ascii : ascii.substring(0, max - 3) + "...";
    }

    // ── Core SMS sender ─────────────────────────────────────────

    private void sendTemplateSms(String phone, String templateId, Map<String, String> variables) {
        if (authKey == null || authKey.isBlank()) {
            log.warn("MSG91 auth key not configured, skipping SMS");
            return;
        }

        try {
            String mobile = normalizePhone(phone);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("authkey", authKey);

            // MSG91 Flow API format. Variables go out as plain GSM text: "₹" would switch the whole
            // SMS to Unicode (70 chars/part instead of 160, so double cost) and risks DLT mismatch.
            Map<String, Object> recipient = new java.util.HashMap<>();
            variables.forEach((k, v) -> recipient.put(k, smsSafe(v)));
            recipient.put("mobiles", mobile);

            Map<String, Object> body = Map.of(
                    "template_id", templateId,
                    "sender", senderId,
                    "short_url", "0",
                    "recipients", List.of(recipient)
            );

            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(
                    baseUrl + "/flow/", request, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                log.debug("MSG91 SMS sent to {} template={}", maskPhone(phone), templateId);
            } else {
                log.error("MSG91 SMS failed for {}: {} {}", maskPhone(phone),
                        response.getStatusCode(), response.getBody());
            }
        } catch (Exception e) {
            log.error("MSG91 SMS send failed for {}: {}", maskPhone(phone), e.getMessage());
        }
    }

    private boolean isConfigured(String templateId) {
        if (templateId == null || templateId.isBlank()) {
            log.debug("SMS template ID not configured, skipping");
            return false;
        }
        return true;
    }

    private String normalizePhone(String phone) {
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.length() == 10) return "91" + digits;
        return digits;
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 6) return "***";
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 3);
    }
}
