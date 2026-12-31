package com.safar.services.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

/** Customers who asked us to call them. Seen by BhramanKaro staff only, never passed to a vendor from here. */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerEnquiryService {

    static final String TOPIC = "customer.enquiry.created";
    static final Set<String> NEEDS = Set.of("STAY", "OTHER", "VENUE", "TENT_HOUSE", "COOK", "DECORATOR", "CAKE_DESIGNER",
            "PHOTOGRAPHER", "MAKEUP_ARTIST", "CARPENTER", "INTERIOR_DESIGNER", "MEHENDI", "DJ", "SINGER", "PANDIT",
            "STAFF_HIRE", "APPLIANCE_RENTAL", "DRIVER_HIRE");
    static final Set<String> STATUSES = Set.of("NEW", "CONTACTED", "BOOKED", "LOST");

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final int MAX_PER_PHONE_PER_DAY = 5;
    private static final int MAX_PER_HOUR = 100;          // no login needed, so cap a flood of fake requests
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final ResilientKafkaService kafka;

    public record Request(String name, String phone, String serviceType, String city, LocalDate eventDate, String message,
                          UUID listingId, String page, String utmSource, String utmMedium, String utmCampaign, String email, String area) {}

    public record Enquiry(long id, String name, String phone, String email, String serviceType, String city, String area, LocalDate eventDate,
                          String message, String vendor, String page, String utmSource, String utmMedium, String utmCampaign,
                          String status, String note, OffsetDateTime contactedAt, OffsetDateTime createdAt) {}

    public void create(Request r) {
        String name = WhatsAppConsentService.clean(r.name(), 120);
        if (name == null) throw new IllegalArgumentException("Please enter your name");
        String phone = LeadImportParser.normalizeMobile(r.phone());
        if (phone == null) throw new IllegalArgumentException("Please enter a 10-digit Indian mobile number");
        if (r.serviceType() == null || !NEEDS.contains(r.serviceType())) throw new IllegalArgumentException("Please choose what you need");
        String city = WhatsAppConsentService.clean(r.city(), 80);
        if (city == null) throw new IllegalArgumentException("Please enter your city");
        String area = WhatsAppConsentService.clean(r.area(), 80);      // optional: area, village or PIN code
        String email = WhatsAppConsentService.email(r.email());      // optional
        LocalDate today = LocalDate.now(IST);
        if (r.eventDate() != null && (r.eventDate().isBefore(today) || r.eventDate().isAfter(today.plusYears(2)))) {
            throw new IllegalArgumentException("Please choose a date from today onwards");
        }
        Integer mine = jdbc.queryForObject("select count(*) from services.customer_enquiries "
                + "where phone = ? and created_at > now() - interval '1 day'", Integer.class, phone);
        if (mine != null && mine >= MAX_PER_PHONE_PER_DAY) {
            throw new IllegalStateException("We already have your requests and will call you soon.");
        }
        Integer lastHour = jdbc.queryForObject("select count(*) from services.customer_enquiries "
                + "where created_at > now() - interval '1 hour'", Integer.class);
        if (lastHour != null && lastHour >= MAX_PER_HOUR) {
            log.warn("Customer enquiry hourly cap reached");
            throw new IllegalStateException("We're getting a lot of requests right now. Please try again in an hour.");
        }

        List<String> vendor = r.listingId() == null ? List.of() : jdbc.queryForList(
                "select business_name from services.service_listings where id = ? and status = 'VERIFIED'", String.class, r.listingId());
        String message = WhatsAppConsentService.clean(r.message(), 500);
        String page = WhatsAppConsentService.clean(r.page(), 200);
        String source = WhatsAppConsentService.clean(r.utmSource(), 60);
        Long id = jdbc.queryForObject("insert into services.customer_enquiries (name, phone, service_type, city, event_date, message, "
                        + "service_listing_id, page, utm_source, utm_medium, utm_campaign, email, area) values (?,?,?,?,?,?,?,?,?,?,?,?,?) returning id",
                Long.class, name, phone, r.serviceType(), city, r.eventDate(), message, vendor.isEmpty() ? null : r.listingId(), page,
                source, WhatsAppConsentService.clean(r.utmMedium(), 60), WhatsAppConsentService.clean(r.utmCampaign(), 60), email, area);

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("id", id);
        event.put("name", name);
        event.put("phone", phone);
        event.put("email", email == null ? "" : email);
        event.put("serviceType", r.serviceType());
        event.put("city", city);
        event.put("area", area == null ? "" : area);
        event.put("eventDate", r.eventDate() == null ? "" : r.eventDate().toString());
        event.put("message", message == null ? "" : message);
        event.put("vendor", vendor.isEmpty() ? "" : vendor.get(0));
        event.put("page", page == null ? "" : page);
        event.put("source", source == null ? "" : source);
        try {
            kafka.send(TOPIC, String.valueOf(id), JSON.writeValueAsString(event));
        } catch (JsonProcessingException | RuntimeException e) {
            log.error("Enquiry {} is saved, but the alert to staff failed: {}", id, e.getMessage());
        }
    }

    /** Newest first; the ones still waiting for a call come before the rest. */
    public List<Enquiry> latest() {
        return jdbc.query("select e.*, l.business_name as vendor from services.customer_enquiries e "
                + "left join services.service_listings l on l.id = e.service_listing_id "
                + "order by (e.status = 'NEW') desc, e.id desc limit 500", (rs, i) -> new Enquiry(
                rs.getLong("id"), rs.getString("name"), rs.getString("phone"), rs.getString("email"), rs.getString("service_type"), rs.getString("city"), rs.getString("area"),
                rs.getObject("event_date", LocalDate.class), rs.getString("message"), rs.getString("vendor"), rs.getString("page"),
                rs.getString("utm_source"), rs.getString("utm_medium"), rs.getString("utm_campaign"), rs.getString("status"),
                rs.getString("note"), rs.getObject("contacted_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class)));
    }

    public void update(long id, String status, String note) {
        if (status == null || !STATUSES.contains(status)) throw new IllegalArgumentException("Unknown status");
        int n = jdbc.update("update services.customer_enquiries set status = ?, note = coalesce(?, note), updated_at = now(), "
                        + "contacted_at = case when ? <> 'NEW' then coalesce(contacted_at, now()) end where id = ?",
                status, WhatsAppConsentService.clean(note, 300), status, id);
        if (n == 0) throw new NoSuchElementException("Enquiry not found");
    }
}
