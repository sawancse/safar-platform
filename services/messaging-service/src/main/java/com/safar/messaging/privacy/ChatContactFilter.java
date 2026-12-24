package com.safar.messaging.privacy;

import com.safar.messaging.dto.SendMessageRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Until two people have a paid booking together, phone numbers, emails and chat links are taken out of
 * their messages before anything is stored. If the booking services can't be asked, they are hidden.
 */
@Component
@Slf4j
public class ChatContactFilter {

    private final BiPredicate<UUID, UUID> contactOpen;

    @Autowired
    public ChatContactFilter(RestTemplateBuilder builder,
                             @Value("${services.booking-service.url:http://localhost:8095}") String bookingUrl,
                             @Value("${services.services-service.url:http://localhost:8093}") String servicesUrl) {
        RestTemplate http = builder.connectTimeout(Duration.ofSeconds(2)).readTimeout(Duration.ofSeconds(3)).build();
        this.contactOpen = (a, b) ->
                ask(http, servicesUrl + "/api/v1/internal/service-contact/open?a={a}&b={b}", a, b)
                        || ask(http, bookingUrl + "/api/v1/internal/bookings/contact-open?a={a}&b={b}", a, b);
    }

    ChatContactFilter(BiPredicate<UUID, UUID> contactOpen) {
        this.contactOpen = contactOpen;
    }

    private static boolean ask(RestTemplate http, String url, UUID a, UUID b) {
        try {
            Map<?, ?> r = http.getForObject(url, Map.class, a, b);
            return r != null && Boolean.TRUE.equals(r.get("open"));
        } catch (Exception e) {
            log.warn("Contact check failed, hiding contact details in this message: {}", e.getMessage());
            return false;
        }
    }

    public SendMessageRequest clean(UUID senderId, SendMessageRequest r) {
        boolean found = ContactText.hasContact(r.content()) || ContactText.hasContact(r.attachmentName())
                || ContactText.hasContact(r.locationLabel());
        if (!found || contactOpen.test(senderId, r.recipientId())) return r;
        return new SendMessageRequest(r.listingId(), r.recipientId(), r.bookingId(), ContactText.hide(r.content()),
                r.messageType(), r.attachmentUrl(), ContactText.hide(r.attachmentName()), r.attachmentSize(),
                r.attachmentType(), r.latitude(), r.longitude(), ContactText.hide(r.locationLabel()));
    }
}
