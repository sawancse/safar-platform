package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.PlainMail;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Emails our own team when a customer asks for a call back, because a quick call wins the booking. */
@Slf4j
@Component
public class CustomerEnquiryConsumer {

    private final EmailGateway email;
    private final ObjectMapper json;
    private final String to;

    public CustomerEnquiryConsumer(EmailGateway email, ObjectMapper json,
                                   @Value("${notification.enquiry-email:contact@bhramankaro.com}") String to) {
        this.email = email;
        this.json = json;
        this.to = to;
    }

    @KafkaListener(topics = "customer.enquiry.created", groupId = "notification-enquiry-group")
    public void onEnquiry(String message) {
        try {
            JsonNode n = json.readTree(message);
            String need = n.path("serviceType").asText().replace('_', ' ').toLowerCase();
            StringBuilder body = new StringBuilder("A customer asked for a call back.\n\n");
            line(body, "Name", n, "name");
            line(body, "Phone", n, "phone");
            line(body, "Email", n, "email");
            body.append("Needs: ").append(need).append('\n');
            line(body, "City", n, "city");
            line(body, "Area", n, "area");
            line(body, "Date", n, "eventDate");
            line(body, "Vendor page", n, "vendor");
            line(body, "Message", n, "message");
            line(body, "Sent from", n, "page");
            line(body, "Came from", n, "source");
            body.append("\nAdmin: https://admin.bhramankaro.com/enquiries");
            email.send(to, "New customer request: " + need + " in " + n.path("city").asText(), PlainMail.html(body.toString()));
        } catch (Exception e) {
            log.error("Enquiry alert email failed: {}", e.getMessage());
        }
    }

    private static void line(StringBuilder body, String label, JsonNode n, String key) {
        String v = n.path(key).asText("");
        if (!v.isBlank()) body.append(label).append(": ").append(v).append('\n');
    }
}
