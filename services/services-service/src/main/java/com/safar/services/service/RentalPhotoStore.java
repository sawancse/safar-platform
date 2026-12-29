package com.safar.services.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Rental photos in media-service: private files, opened with links that work for 15 minutes. */
@Component
@Slf4j
public class RentalPhotoStore {

    private static final ParameterizedTypeReference<Map<String, String>> TEXT_MAP = new ParameterizedTypeReference<>() {};

    private final RestTemplate rest;
    private final String url;

    public RentalPhotoStore(RestTemplate rest, @Value("${services.media-service.url:http://localhost:8088}") String mediaUrl) {
        this.rest = rest;
        this.url = mediaUrl + "/api/v1/internal/media/rental-photos/";
    }

    /** @return the stored file's key */
    public String store(UUID bookingId, byte[] photo) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        try {
            return rest.exchange(url + bookingId, HttpMethod.POST, new HttpEntity<>(photo, h), TEXT_MAP).getBody().get("key");
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException("Please upload a JPG, PNG or WebP photo under 10 MB");
        } catch (Exception e) {
            log.warn("Rental photo for {} not stored: {}", bookingId, e.getMessage());
            throw new IllegalStateException("The photo could not be saved. Please try again");
        }
    }

    /** key → link; empty when media-service can't be reached, so the page still opens. */
    public Map<String, String> links(List<String> keys) {
        if (keys.isEmpty()) return Map.of();
        try {
            return rest.exchange(url + "links", HttpMethod.POST, new HttpEntity<>(keys), TEXT_MAP).getBody();
        } catch (Exception e) {
            log.warn("Rental photo links failed: {}", e.getMessage());
            return Map.of();
        }
    }
}
