package com.safar.services.controller;

import com.safar.services.entity.ChefBooking;
import com.safar.services.entity.EventBooking;
import com.safar.services.privacy.ContactAccess;
import com.safar.services.service.InvoiceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class InvoiceController {

    private final InvoiceService invoiceService;
    private final ContactAccess contact;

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
