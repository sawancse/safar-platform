package com.safar.hotels.config;

import com.safar.hotels.supplier.HotelSupplierException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void soldOutRoomIsA409WithAPlainMessage() {
        ProblemDetail pd = handler.handleSupplier(new HotelSupplierException(
                "LiteAPI 409 on POST https://book.liteapi.travel/v3.0/rates/prebook (code 2001): no availability found",
                "2001", 409, null, true));
        assertThat(pd.getStatus()).isEqualTo(409);
        assertThat(pd.getDetail()).contains("sold out").doesNotContain("liteapi");
        assertThat(pd.getProperties()).containsEntry("supplierCode", "2001");
    }

    @Test
    void otherSupplierRefusalIs422() {
        ProblemDetail pd = handler.handleSupplier(new HotelSupplierException("LiteAPI 400 (code 4002)", "4002", 400, null, true));
        assertThat(pd.getStatus()).isEqualTo(422);
    }

    @Test
    void unknownOutcomeIsNever502Or504() {
        ProblemDetail timeout = handler.handleSupplier(new HotelSupplierException("LiteAPI call failed", null, new RuntimeException()));
        ProblemDetail serverError = handler.handleSupplier(new HotelSupplierException("LiteAPI 503", null, 503, null, false));
        ProblemDetail noReply = handler.handleSupplier(new HotelSupplierException("LiteAPI prebook returned no price"));
        for (ProblemDetail pd : new ProblemDetail[]{timeout, serverError, noReply}) {
            assertThat(pd.getStatus()).isNotIn(502, 504);
            assertThat(pd.getDetail()).doesNotContain("LiteAPI");
        }
        assertThat(timeout.getStatus()).isEqualTo(424);
    }
}
