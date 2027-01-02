package com.safar.services.service;

import com.safar.services.entity.EventBooking;
import com.safar.services.entity.enums.EventBookingStatus;
import com.safar.services.repository.ChefBookingRepository;
import com.safar.services.entity.EventBookingVendor;
import com.safar.services.entity.PartnerVendor;
import com.safar.services.entity.enums.VendorAssignmentStatus;
import com.safar.services.repository.EventBookingRepository;
import com.safar.services.repository.EventBookingVendorRepository;
import com.safar.services.repository.PartnerVendorRepository;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InvoiceServiceTest {

    /** ₹531 rental: ₹565.50 was charged, of which ₹300 is the refundable deposit. */
    @Test
    void depositIsListedApartSoTheInvoiceAddsUp() {
        EventBooking e = new EventBooking();
        e.setId(UUID.randomUUID());
        e.setStatus(EventBookingStatus.ADVANCE_PAID);
        e.setInvoiceNumber("SINV-1");
        e.setTotalAmountPaise(53100L);
        e.setAdvanceAmountPaise(56550L);
        e.setBalanceAmountPaise(26550L);
        e.setDepositPaise(30000L);

        Map<String, Object> inv = invoiceOf(e);

        long advance = (long) inv.get("advancePaidPaise") - (long) inv.get("depositPaise");
        assertThat((long) inv.get("totalPaise") - advance).isEqualTo(inv.get("balanceDuePaise"));
    }

    @Test
    void fullyPaidWhileTheJobRuns_listsBothPayments() {
        EventBooking e = new EventBooking();
        e.setId(UUID.randomUUID());
        e.setStatus(EventBookingStatus.IN_PROGRESS);
        e.setInvoiceNumber("SINV-3");
        e.setTotalAmountPaise(53100L);
        e.setAdvanceAmountPaise(56550L);
        e.setBalanceAmountPaise(26550L);
        e.setDepositPaise(30000L);
        e.setBalancePaidAt(java.time.OffsetDateTime.now());
        assertThat(invoiceOf(e)).containsEntry("balancePaidPaise", 26550L).containsEntry("balanceDuePaise", 0L).containsEntry("advancePaid", true);
    }

    @Test
    void gstNumberIsPrintedOnlyWhenItIsSet() {
        EventBooking e = new EventBooking();
        e.setId(UUID.randomUUID());
        e.setStatus(EventBookingStatus.CONFIRMED);
        e.setInvoiceNumber("SINV-4");
        e.setBalanceAmountPaise(0L);
        EventBookingRepository events = mock(EventBookingRepository.class);
        when(events.findById(e.getId())).thenReturn(Optional.of(e));
        InvoiceService service = new InvoiceService(mock(ChefBookingRepository.class), events, mock(EventBookingVendorRepository.class), mock(PartnerVendorRepository.class));
        assertThat(service.generateEventInvoice(e.getId())).doesNotContainKey("gstin");
        org.springframework.test.util.ReflectionTestUtils.setField(service, "companyGstin", "29ABCDE1234F1Z5");
        assertThat(service.generateEventInvoice(e.getId())).containsEntry("gstin", "29ABCDE1234F1Z5");
    }

    @Test
    void theVendorOurTeamAssignedIsNamed_otherwiseTheOneOnTheBooking() {
        EventBooking e = new EventBooking();
        e.setId(UUID.randomUUID());
        e.setStatus(EventBookingStatus.COMPLETED);
        e.setInvoiceNumber("SINV-5");
        e.setBalanceAmountPaise(0L);
        EventBookingRepository events = mock(EventBookingRepository.class);
        EventBookingVendorRepository rows = mock(EventBookingVendorRepository.class);
        PartnerVendorRepository vendors = mock(PartnerVendorRepository.class);
        when(events.findById(e.getId())).thenReturn(Optional.of(e));
        InvoiceService service = new InvoiceService(mock(ChefBookingRepository.class), events, rows, vendors);
        assertThat(service.generateEventInvoice(e.getId()).get("chefName")).isNull();
        e.setChefName("Sunita");
        assertThat(service.generateEventInvoice(e.getId())).containsEntry("chefName", "Sunita");
        UUID vendorId = UUID.randomUUID();
        when(rows.findFirstByEventBookingIdAndStatusNot(e.getId(), VendorAssignmentStatus.CANCELLED))
                .thenReturn(Optional.of(EventBookingVendor.builder().vendorId(vendorId).build()));
        when(vendors.findById(vendorId)).thenReturn(Optional.of(PartnerVendor.builder().businessName("Ramesh Hotel wala").build()));
        assertThat(service.generateEventInvoice(e.getId())).containsEntry("chefName", "Ramesh Hotel wala");
    }

    @Test
    void noDepositIsZero() {
        EventBooking e = new EventBooking();
        e.setId(UUID.randomUUID());
        e.setStatus(EventBookingStatus.CONFIRMED);
        e.setInvoiceNumber("SINV-2");
        e.setBalanceAmountPaise(0L);
        e.setDepositPaise(null);
        assertThat(invoiceOf(e).get("depositPaise")).isEqualTo(0L);
    }

    private static Map<String, Object> invoiceOf(EventBooking e) {
        EventBookingRepository repo = mock(EventBookingRepository.class);
        when(repo.findById(e.getId())).thenReturn(Optional.of(e));
        return new InvoiceService(mock(ChefBookingRepository.class), repo, mock(EventBookingVendorRepository.class), mock(PartnerVendorRepository.class)).generateEventInvoice(e.getId());
    }
}
