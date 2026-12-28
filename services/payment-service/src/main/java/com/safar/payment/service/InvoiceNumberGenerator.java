package com.safar.payment.service;

import com.safar.payment.repository.HostInvoiceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class InvoiceNumberGenerator {

    private final HostInvoiceRepository invoices;

    public String next() {
        return String.format("SAF-INV-%06d", invoices.nextInvoiceNumber());
    }
}
