package com.safar.services.controller;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.privacy.ContactAccess;
import com.safar.services.repository.CancellationRefundRepository;
import com.safar.services.service.InvoiceService;
import com.safar.services.service.PaymentClient;
import com.safar.services.service.PaymentTimeline;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class InvoiceController {

    private final InvoiceService invoiceService;
    private final ContactAccess contact;
    private final PaymentClient payments;
    private final CancellationRefundRepository refunds;

    /** What the customer paid and still owes: for that customer and our team, not the partner. */
    @GetMapping("/api/v1/chef-events/{id}/payments")
    public List<PaymentTimeline.Step> eventPayments(@PathVariable UUID id, Authentication auth) {
        EventBooking b = contact.event(id);
        notThePartner(contact.roleOn(b, auth));
        return PaymentTimeline.of(b, payments.capturedForBookings(List.of(id)), refunds.findByBookingId(id));
    }

    @GetMapping("/api/v1/chef-bookings/{id}/payments")
    public List<PaymentTimeline.Step> cookBookingPayments(@PathVariable UUID id, Authentication auth) {
        ChefBooking b = contact.cookBooking(id);
        notThePartner(contact.roleOn(b, auth));
        return PaymentTimeline.of(b, payments.capturedForBookings(List.of(id)), refunds.findByBookingId(id));
    }

    private static void notThePartner(ContactAccess.Role role) {
        if (role == ContactAccess.Role.PARTNER) throw new NoSuchElementException("Booking not found");
    }

    @GetMapping("/api/v1/chef-bookings/{id}/invoice")
    public ResponseEntity<Map<String, Object>> getBookingInvoice(@PathVariable UUID id, Authentication auth) {
        ChefBooking seen = contact.view(contact.cookBooking(id), auth);
        Map<String, Object> invoice = invoiceService.generateBookingInvoice(id);
        invoice.put("address", seen.getAddress());
        return ResponseEntity.ok(invoice);
    }

    @GetMapping("/api/v1/chef-events/{id}/invoice")
    public ResponseEntity<Map<String, Object>> getEventInvoice(@PathVariable UUID id, Authentication auth) {
        EventBooking seen = contact.view(contact.event(id), auth);
        Map<String, Object> invoice = invoiceService.generateEventInvoice(id);
        invoice.put("venueAddress", seen.getVenueAddress());
        return ResponseEntity.ok(invoice);
    }
}
