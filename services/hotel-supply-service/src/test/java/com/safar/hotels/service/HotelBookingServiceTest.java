package com.safar.hotels.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.hotels.config.HotelsProperties;
import com.safar.hotels.dto.HotelDtos.*;
import com.safar.hotels.entity.HotelBooking;
import com.safar.hotels.entity.HotelBookingStatus;
import com.safar.hotels.repository.HotelBookingRepository;
import com.safar.hotels.supplier.HotelSupplier;
import com.safar.hotels.supplier.HotelSupplierException;
import com.safar.hotels.supplier.HotelSupplierRegistry;
import com.safar.hotels.supplier.HotelSupplyAdapter;
import com.safar.hotels.supplier.model.SupplierModels.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HotelBookingServiceTest {

    private final UUID user = UUID.randomUUID();
    private HotelBookingRepository repo;
    private HotelSupplierRegistry registry;
    private HotelSupplyAdapter adapter;
    private RazorpayService razorpay;
    private HotelEventPublisher events;
    private HotelsProperties props;
    private HotelBookingService svc;
    private final ObjectMapper om = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        repo = mock(HotelBookingRepository.class);
        registry = mock(HotelSupplierRegistry.class);
        adapter = mock(HotelSupplyAdapter.class);
        razorpay = mock(RazorpayService.class);
        events = mock(HotelEventPublisher.class);
        props = new HotelsProperties();
        props.setEnabled(true);
        when(repo.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(registry.requireActive(HotelSupplier.LITEAPI)).thenReturn(adapter);
        when(registry.get(HotelSupplier.LITEAPI)).thenReturn(adapter);
        svc = new HotelBookingService(repo, registry, mock(HotelSearchService.class),
                mock(MarkupService.class), razorpay, events, props, om);
    }

    private HotelBooking pending() throws Exception {
        HotelBooking b = HotelBooking.builder()
                .id(UUID.randomUUID()).bookingRef("HBTEST0001").userId(user)
                .supplier(HotelSupplier.LITEAPI).supplierHotelId("lp1").supplierOfferId("OFF")
                .supplierPrebookId("PB1").checkin(LocalDate.now().plusDays(10)).checkout(LocalDate.now().plusDays(12))
                .rooms(1).adults(2).netAmountPaise(500000L).markupPaise(50000L).sellAmountPaise(550000L)
                .status(HotelBookingStatus.PAYMENT_PENDING).razorpayOrderId("order_1")
                .priceExpiresAt(Instant.now().plusSeconds(600))
                .holderJson(om.writeValueAsString(new Guest("A", "B", "a@b.in", "9999999999")))
                .guestsJson(om.writeValueAsString(List.of(new RoomGuest(1, "A", "B", "a@b.in"))))
                .build();
        when(repo.findById(b.getId())).thenReturn(Optional.of(b));
        return b;
    }

    @Test
    void confirm_booksAtSupplier_withOurBookingIdAsClientReference() throws Exception {
        HotelBooking b = pending();
        when(razorpay.verifyPaymentSignature("order_1", "pay_1", "sig")).thenReturn(true);
        when(adapter.book(any())).thenReturn(new SupplierBookingResult("BK1", "CONFIRMED", "HC1", 500000));

        HotelBookingView v = svc.confirmPayment(user, b.getId(), new ConfirmPaymentRequest("order_1", "pay_1", "sig"));

        assertEquals("CONFIRMED", v.status());
        assertEquals("BK1", b.getSupplierBookingId());
        verify(adapter).book(argThat(r -> r.clientReference().equals(b.getId().toString()) && r.prebookId().equals("PB1")));
        verify(events).confirmed(b);
        verify(razorpay, never()).refund(any(), anyLong(), any());
    }

    @Test
    void confirm_supplierFailure_refundsInFull() throws Exception {
        HotelBooking b = pending();
        when(razorpay.verifyPaymentSignature(any(), any(), any())).thenReturn(true);
        when(adapter.book(any())).thenThrow(new HotelSupplierException("sold out"));
        when(razorpay.refund("pay_1", 550000L, "HBTEST0001")).thenReturn("rfnd_1");

        HotelBookingView v = svc.confirmPayment(user, b.getId(), new ConfirmPaymentRequest("order_1", "pay_1", "sig"));

        assertEquals("REFUNDED", v.status());
        assertEquals(550000L, b.getRefundAmountPaise());
        assertEquals("rfnd_1", b.getRefundId());
        verify(events, never()).confirmed(any());
    }

    @Test
    void confirm_refundFailure_leavesFailedForAdmin() throws Exception {
        HotelBooking b = pending();
        when(razorpay.verifyPaymentSignature(any(), any(), any())).thenReturn(true);
        when(adapter.book(any())).thenThrow(new HotelSupplierException("sold out"));
        when(razorpay.refund(any(), anyLong(), any())).thenThrow(new IllegalStateException("razorpay down"));

        HotelBookingView v = svc.confirmPayment(user, b.getId(), new ConfirmPaymentRequest("order_1", "pay_1", "sig"));
        assertEquals("FAILED", v.status());
        assertTrue(b.getFailureReason().contains("refund failed"));
    }

    @Test
    void confirm_badSignature_neverCallsSupplier() throws Exception {
        HotelBooking b = pending();
        when(razorpay.verifyPaymentSignature(any(), any(), any())).thenReturn(false);
        assertThrows(IllegalArgumentException.class,
                () -> svc.confirmPayment(user, b.getId(), new ConfirmPaymentRequest("order_1", "pay_1", "bad")));
        verify(adapter, never()).book(any());
        assertEquals(HotelBookingStatus.PAYMENT_PENDING, b.getStatus());
    }

    @Test
    void confirm_orderMismatch_rejected() throws Exception {
        HotelBooking b = pending();
        assertThrows(IllegalArgumentException.class,
                () -> svc.confirmPayment(user, b.getId(), new ConfirmPaymentRequest("order_OTHER", "pay_1", "sig")));
        verify(adapter, never()).book(any());
    }

    @Test
    void otherUsersBooking_forbidden() throws Exception {
        HotelBooking b = pending();
        assertThrows(AccessDeniedException.class, () -> svc.get(UUID.randomUUID(), b.getId()));
    }

    @Test
    void sandboxConfirm_onlyWhenFlagOnAndRazorpayUnset() throws Exception {
        HotelBooking b = pending();
        b.setRazorpayOrderId("sandbox_HBTEST0001");
        assertThrows(IllegalStateException.class, () -> svc.confirmPayment(user, b.getId(), null));

        props.getPayment().setSandboxConfirm(true);
        when(adapter.book(any())).thenReturn(new SupplierBookingResult("BK1", "CONFIRMED", null, 0));
        assertEquals("CONFIRMED", svc.confirmPayment(user, b.getId(), null).status());
    }

    private HotelBooking confirmed() throws Exception {
        HotelBooking b = pending();
        b.setStatus(HotelBookingStatus.CONFIRMED);
        b.setSupplierBookingId("BK1");
        b.setRazorpayPaymentId("pay_1");
        return b;
    }

    @Test
    void cancel_free_refundsFullSellPrice() throws Exception {
        HotelBooking b = confirmed();
        when(adapter.cancel("BK1")).thenReturn(new SupplierCancelResult(true, "CANCELLED", 0, 500000));
        when(razorpay.refund("pay_1", 550000L, "HBTEST0001")).thenReturn("rfnd_2");

        HotelBookingView v = svc.cancel(user, b.getId());
        assertEquals("CANCELLED", v.status());
        assertEquals(550000L, b.getRefundAmountPaise());
        verify(events).cancelled(b);
    }

    @Test
    void cancel_withSupplierFee_refundsNetMinusFee() throws Exception {
        HotelBooking b = confirmed();
        when(adapter.cancel("BK1")).thenReturn(new SupplierCancelResult(true, "CANCELLED_WITH_CHARGES", 200000, 300000));
        when(razorpay.refund("pay_1", 350000L, "HBTEST0001")).thenReturn("rfnd_3");

        svc.cancel(user, b.getId());
        // guest loses exactly the supplier fee shown in the policy: 5500 - 2000
        assertEquals(350000L, b.getRefundAmountPaise());
        assertEquals(200000L, b.getSupplierCancelFeePaise());
    }

    @Test
    void cancel_nonRefundable_noRefundCall() throws Exception {
        HotelBooking b = confirmed();
        when(adapter.cancel("BK1")).thenReturn(new SupplierCancelResult(true, "CANCELLED_WITH_CHARGES", 500000, 0));
        svc.cancel(user, b.getId());
        assertEquals(0L, b.getRefundAmountPaise());
        verify(razorpay, never()).refund(any(), anyLong(), any());
    }

    @Test
    void cancel_supplierRefuses_staysConfirmed() throws Exception {
        HotelBooking b = confirmed();
        when(adapter.cancel("BK1")).thenReturn(new SupplierCancelResult(false, "CONFIRMED", 0, 0));
        assertThrows(IllegalStateException.class, () -> svc.cancel(user, b.getId()));
        assertEquals(HotelBookingStatus.CONFIRMED, b.getStatus());
    }

    @Test
    void paymentOrder_afterLockExpiry_expiresBooking() throws Exception {
        HotelBooking b = pending();
        b.setStatus(HotelBookingStatus.PRICE_CHECKED);
        b.setPriceExpiresAt(Instant.now().minusSeconds(5));
        PaymentOrderRequest req = new PaymentOrderRequest(new GuestInput("A", "B", "a@b.in", "9999999999"), null);
        assertThrows(IllegalStateException.class, () -> svc.createPaymentOrder(user, b.getId(), req));
        assertEquals(HotelBookingStatus.EXPIRED, b.getStatus());
    }

    @Test
    void paymentOrder_retryReusesOpenOrder() throws Exception {
        HotelBooking b = pending();                    // PAYMENT_PENDING with order_1
        when(razorpay.isConfigured()).thenReturn(true);
        PaymentOrderResponse r = svc.createPaymentOrder(user, b.getId(),
                new PaymentOrderRequest(new GuestInput("A", "B", "a@b.in", "9999999999"), null));
        assertEquals("order_1", r.razorpayOrderId());
        verify(razorpay, never()).createOrder(anyLong(), any());
    }

    @Test
    void paymentOrder_usesServerAmount() throws Exception {
        HotelBooking b = pending();
        b.setStatus(HotelBookingStatus.PRICE_CHECKED);
        when(razorpay.isConfigured()).thenReturn(true);
        when(razorpay.createOrder(550000L, "HBTEST0001")).thenReturn("order_9");
        PaymentOrderResponse r = svc.createPaymentOrder(user, b.getId(),
                new PaymentOrderRequest(new GuestInput("A", "B", "a@b.in", "9999999999"), null));
        assertEquals("order_9", r.razorpayOrderId());
        assertEquals(550000L, r.amountPaise());
        assertEquals(HotelBookingStatus.PAYMENT_PENDING, b.getStatus());
    }

    // ── review fixes: unknown supplier outcome, lost confirm, refund retry ──

    @Test
    void confirm_unclearSupplierResult_lookupFindsBooking_confirms() throws Exception {
        HotelBooking b = pending();
        when(razorpay.verifyPaymentSignature(any(), any(), any())).thenReturn(true);
        when(adapter.book(any())).thenThrow(new HotelSupplierException("timeout", null, null, null, false));
        when(adapter.findBooking(b.getId().toString()))
                .thenReturn(Optional.of(new SupplierBookingResult("BK7", "CONFIRMED", null, 500000)));

        assertEquals("CONFIRMED", svc.confirmPayment(user, b.getId(), new ConfirmPaymentRequest("order_1", "pay_1", "sig")).status());
        assertEquals("BK7", b.getSupplierBookingId());
        verify(razorpay, never()).refund(any(), anyLong(), any());
    }

    @Test
    void confirm_unclearSupplierResult_noLookup_staysPaid_noRefund() throws Exception {
        HotelBooking b = pending();
        when(razorpay.verifyPaymentSignature(any(), any(), any())).thenReturn(true);
        when(adapter.book(any())).thenThrow(new HotelSupplierException("502", null, 502, null, false));
        when(adapter.findBooking(any())).thenThrow(new HotelSupplierException("down", null, null, null, false));

        assertEquals("PAID", svc.confirmPayment(user, b.getId(), new ConfirmPaymentRequest("order_1", "pay_1", "sig")).status());
        assertTrue(b.getFailureReason().contains("unclear"));
        verify(razorpay, never()).refund(any(), anyLong(), any());
    }

    @Test
    void adminRetry_paid_rebooksIdempotently() throws Exception {
        HotelBooking b = pending();
        b.setStatus(HotelBookingStatus.PAID);
        b.setRazorpayPaymentId("pay_1");
        when(adapter.book(any())).thenReturn(new SupplierBookingResult("BK8", "CONFIRMED", null, 0));
        assertEquals(HotelBookingStatus.CONFIRMED, svc.adminRetry(b.getId()).getStatus());
        verify(adapter).book(argThat(r -> r.clientReference().equals(b.getId().toString())));
    }

    @Test
    void paymentOrder_whenOrderAlreadyPaid_recoversInsteadOfNewOrder() throws Exception {
        HotelBooking b = pending();
        b.setPriceExpiresAt(Instant.now().minusSeconds(60));          // lock lapsed while paying
        when(razorpay.isConfigured()).thenReturn(true);
        when(razorpay.capturedPaymentId("order_1")).thenReturn(Optional.of("pay_lost"));
        when(adapter.book(any())).thenReturn(new SupplierBookingResult("BK9", "CONFIRMED", null, 0));

        assertThrows(IllegalStateException.class, () -> svc.createPaymentOrder(user, b.getId(),
                new PaymentOrderRequest(new GuestInput("A", "B", "a@b.in", "9999999999"), null)));
        assertEquals(HotelBookingStatus.CONFIRMED, b.getStatus());
        assertEquals("pay_lost", b.getRazorpayPaymentId());
        verify(razorpay, never()).createOrder(anyLong(), any());
    }

    @Test
    void cancel_refundFails_thenAdminRetryPaysRefundDue() throws Exception {
        HotelBooking b = confirmed();
        when(adapter.cancel("BK1")).thenReturn(new SupplierCancelResult(true, "CANCELLED", 0, 500000));
        when(razorpay.refund("pay_1", 550000L, "HBTEST0001"))
                .thenThrow(new IllegalStateException("razorpay down"))
                .thenReturn("rfnd_ok");

        svc.cancel(user, b.getId());
        assertEquals(550000L, b.getRefundDuePaise());
        assertNull(b.getRefundId());

        svc.adminRetry(b.getId());
        assertEquals("rfnd_ok", b.getRefundId());
        assertEquals(550000L, b.getRefundAmountPaise());
    }

    @Test
    void cancel_unclearReply_butCancelledAtSupplier_recordsWithoutAutoRefund() throws Exception {
        HotelBooking b = confirmed();
        when(adapter.cancel("BK1")).thenThrow(new HotelSupplierException("timeout", null, null, null, false));
        when(adapter.getBooking("BK1")).thenReturn(Optional.of(new SupplierBookingResult("BK1", "CANCELLED", null, 0)));

        assertEquals("CANCELLED", svc.cancel(user, b.getId()).status());
        assertNull(b.getRefundDuePaise());
        verify(razorpay, never()).refund(any(), anyLong(), any());
    }

    @Test
    void cancel_supplierRefuses409_staysConfirmed() throws Exception {
        HotelBooking b = confirmed();
        when(adapter.cancel("BK1")).thenThrow(new HotelSupplierException("40901", "40901", 409, null, true));
        assertThrows(IllegalStateException.class, () -> svc.cancel(user, b.getId()));
        assertEquals(HotelBookingStatus.CONFIRMED, b.getStatus());
    }

    @Test
    void checkPayment_upiCallbackLost_recoversAndConfirms() throws Exception {
        HotelBooking b = pending();
        when(razorpay.isConfigured()).thenReturn(true);
        when(razorpay.capturedPaymentId("order_1")).thenReturn(Optional.of("pay_upi"));
        when(adapter.book(any())).thenReturn(new SupplierBookingResult("BK10", "CONFIRMED", null, 0));

        assertEquals("CONFIRMED", svc.checkPayment(user, b.getId()).status());
        assertEquals("pay_upi", b.getRazorpayPaymentId());
    }

    @Test
    void checkPayment_notPaidYet_noChange() throws Exception {
        HotelBooking b = pending();
        when(razorpay.isConfigured()).thenReturn(true);
        when(razorpay.capturedPaymentId("order_1")).thenReturn(Optional.empty());

        assertEquals("PAYMENT_PENDING", svc.checkPayment(user, b.getId()).status());
        verify(adapter, never()).book(any());
    }

    @Test
    void checkPayment_otherUser_forbidden() throws Exception {
        HotelBooking b = pending();
        assertThrows(RuntimeException.class, () -> svc.checkPayment(UUID.randomUUID(), b.getId()));
        verify(razorpay, never()).capturedPaymentId(any());
    }
}