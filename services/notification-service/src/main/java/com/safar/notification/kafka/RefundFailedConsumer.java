package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.PlainMail;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;

/** Emails our own team when a customer's refund failed, so nobody has to find it in admin. */
@Slf4j
@Component
public class RefundFailedConsumer {

    private final EmailGateway email;
    private final ObjectMapper json;
    private final String team;

    public RefundFailedConsumer(EmailGateway email, ObjectMapper json,
                                @Value("${notification.enquiry-email:contact@bhramankaro.com}") String team) {
        this.email = email;
        this.json = json;
        this.team = team;
    }

    @KafkaListener(topics = "refund.failed", groupId = "notification-refund-failed-group")
    public void onRefundFailed(String message) {
        try {
            JsonNode n = json.readTree(message);
            String ref = n.path("bookingRef").asText("");
            if (ref.isBlank()) ref = n.path("bookingId").asText();
            String error = n.path("error").asText("");
            boolean willRetry = n.path("willRetry").asBoolean(false);
            long paise = n.path("amountPaise").asLong(0);
            String amount = paise > 0 ? inr(paise) + " " : "";

            StringBuilder body = new StringBuilder("A refund to a customer failed.\n\n");
            body.append("Booking: ").append(ref).append('\n');
            body.append("Refund: ").append(n.path("what").asText("Refund")).append('\n');
            if (paise > 0) body.append("Amount: ").append(inr(paise)).append('\n');
            if (!error.isBlank()) body.append("Reason: ").append(error).append('\n');
            body.append("Tries so far: ").append(n.path("tries").asInt(1)).append("\n\n");
            if (error.toLowerCase(Locale.ROOT).contains("enough balance")) {
                body.append("What to do: add money to the Razorpay balance").append(amount.isEmpty() ? "" : ", at least " + inr(paise)).append(".\n");
            }
            body.append(willRetry
                    ? "The system tries again by itself in 30 to 60 minutes."
                    : "The system will NOT try again by itself. Press Retry in admin once the cause is fixed.");
            body.append("\n\nAdmin: https://admin.bhramankaro.com/").append(n.path("page").asText("refunds"));
            email.send(team, (willRetry ? "Refund failed: " : "Action needed, refund failed: ") + amount + "for " + ref,
                    PlainMail.html(body.toString()));
        } catch (Exception e) {
            log.error("Refund alert email failed: {}", e.getMessage());
        }
    }

    private static String inr(long paise) {
        NumberFormat f = NumberFormat.getNumberInstance(Locale.of("en", "IN"));
        f.setMinimumFractionDigits(paise % 100 == 0 ? 0 : 2);
        return "\u20B9" + f.format(BigDecimal.valueOf(paise, 2));
    }
}
