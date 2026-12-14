package com.safar.hotels.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class WebClientConfig {

    @Value("${razorpay.base-url:https://api.razorpay.com}")
    private String razorpayBaseUrl;

    @Bean
    public WebClient razorpayWebClient(WebClient.Builder builder) {
        return builder.clone()
                .baseUrl(razorpayBaseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /** Supplier client. Rate responses for a whole city can be several MB, so raise the buffer. */
    @Bean
    public WebClient supplierWebClient(WebClient.Builder builder) {
        return builder.clone()
                .exchangeStrategies(ExchangeStrategies.builder()
                        .codecs(c -> c.defaultCodecs().maxInMemorySize(32 * 1024 * 1024))
                        .build())
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }
}
