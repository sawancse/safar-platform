package com.safar.payment.service;

import com.safar.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PaymentAmountGuardTest {

    final UUID id = UUID.randomUUID();
    final String stay = "http://b/api/v1/internal/bookings/" + id + "/online-payment-due";
    final String service = "http://s/api/v1/internal/service-bookings/" + id + "/online-payment-due";
    MockRestServiceServer http;
    PaymentAmountGuard guard;

    @BeforeEach
    void setUp() {
        RestTemplate rt = new RestTemplate();
        http = MockRestServiceServer.createServer(rt);
        guard = new PaymentAmountGuard(rt);
        ReflectionTestUtils.setField(guard, "bookingServiceUrl", "http://b");
        ReflectionTestUtils.setField(guard, "servicesServiceUrl", "http://s");
    }

    private void answers(String url, String json) {
        http.expect(requestTo(url)).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    @Test
    void acceptsExactlyWhatIsDue() {
        answers(stay, "{\"amountsPaise\":[354000]}");
        assertThatCode(() -> guard.check(id, 354_000)).doesNotThrowAnyException();
    }

    @Test
    void refusesOneRupeeForAStay() {
        answers(stay, "{\"amountsPaise\":[354000]}");
        assertThatThrownBy(() -> guard.check(id, 100)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void checksServiceBookingsToo() {
        http.expect(requestTo(stay)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        answers(service, "{\"amountsPaise\":[3000]}");
        assertThatThrownBy(() -> guard.check(id, 27_000)).isInstanceOf(IllegalArgumentException.class);
        http.verify();
    }

    @Test
    void refusesWhenNothingIsDueOrTheBookingIsUnknown() {
        answers(stay, "{\"amountsPaise\":[]}");
        assertThatThrownBy(() -> guard.check(id, 100)).hasMessageContaining("Nothing can be paid");
        http.reset();
        http.expect(requestTo(stay)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        http.expect(requestTo(service)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> guard.check(id, 100)).hasMessageContaining("not found");
    }

    @Test
    void takesNoMoneyWhenTheBookingCannotBeChecked() {
        http.expect(requestTo(stay)).andRespond(withServerError());
        assertThatThrownBy(() -> guard.check(id, 354_000)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aRefusedAmountNeverReachesRazorpay() {
        RazorpayGateway razorpay = mock(RazorpayGateway.class);
        PaymentRepository repo = mock(PaymentRepository.class);
        PaymentAmountGuard refusing = mock(PaymentAmountGuard.class);
        doThrow(new IllegalArgumentException("no")).when(refusing).check(any(), anyLong());
        BookingPaymentService svc = new BookingPaymentService(razorpay, repo, null, null, null, null, refusing);
        assertThatThrownBy(() -> svc.createOrder(id, 100L)).hasMessage("no");
        assertThatThrownBy(() -> svc.createBalancePaymentLink(id, 100L, null, null, null)).hasMessage("no");
        verifyNoInteractions(razorpay, repo);
    }
}
