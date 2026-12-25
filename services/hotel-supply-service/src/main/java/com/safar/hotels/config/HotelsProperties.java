package com.safar.hotels.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/** All hotel-supply switches. See application.yml and docs/architecture-hotel-supply-liteapi.md §2. */
@Data
@ConfigurationProperties(prefix = "hotels")
public class HotelsProperties {

    /** Master switch. false → public/user hotel endpoints answer 503. Admin endpoints stay up. */
    private boolean enabled = false;
    private String primary = "LITEAPI";
    private String guestNationality = "IN";
    private String currency = "INR";
    private int priceLockMinutes = 20;
    private int maxHotelsPerSearch = 60;

    private Markup markup = new Markup();
    private Payment payment = new Payment();
    private LiteApi liteapi = new LiteApi();
    private Tbo tbo = new Tbo();

    @Data
    public static class Markup {
        private BigDecimal defaultPercent = BigDecimal.TEN;
        private long minPaise = 15000;
    }

    @Data
    public static class Payment {
        private boolean sandboxConfirm = false;
    }

    @Data
    public static class LiteApi {
        private boolean enabled = true;
        private String apiKey = "";
        private String baseUrl = "https://api.liteapi.travel/v3.0";
        private String bookUrl = "https://book.liteapi.travel/v3.0";
        private String paymentMethod = "ACC_CREDIT_CARD";
        /** Sent as usePaymentSdk at prebook. false: guests pay us, LiteAPI charges our card (their advice, 2026-12-25). */
        private boolean usePaymentSdk = false;
        private int timeoutSeconds = 20;
        private int maxRatesPerHotel = 5;
        /** LiteAPI's own margin in % on search prices. 0 is refused at prebook (code 2001,
         *  "provider price exceeds locked selling price", seen 2026-12-21); 1+ works. Our markup comes on top. */
        private double margin = 3;
    }

    @Data
    public static class Tbo {
        private boolean enabled = false;
        private String username = "";
        private String password = "";
        private String baseUrl = "";
    }
}
