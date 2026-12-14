package com.safar.hotels.config;

import io.netty.resolver.DefaultAddressResolverGroup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

@Configuration
public class WebClientConfig {

    @Value("${razorpay.base-url:https://api.razorpay.com}")
    private String razorpayBaseUrl;

    /**
     * Use the OS/JVM DNS resolver. Reactor Netty's own async resolver failed on this Windows
     * host ("Failed to resolve 'api.liteapi.travel' [A(1), AAAA(28)]") while the OS resolved fine.
     */
    private static ReactorClientHttpConnector connector() {
        return new ReactorClientHttpConnector(HttpClient.create().resolver(DefaultAddressResolverGroup.INSTANCE));
    }

    @Bean
    public WebClient razorpayWebClient(WebClient.Builder builder) {
        return builder.clone()
                .clientConnector(connector())
                .baseUrl(razorpayBaseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /** Supplier client. Rate responses for a whole city can be several MB, so raise the buffer. */
    @Bean
    public WebClient supplierWebClient(WebClient.Builder builder) {
        return builder.clone()
                .clientConnector(connector())
                .exchangeStrategies(ExchangeStrategies.builder()
                        .codecs(c -> c.defaultCodecs().maxInMemorySize(32 * 1024 * 1024))
                        .build())
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }
}
