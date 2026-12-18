package com.safar.services.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Checks the photo / video links a customer attaches to a review. Reviews are public, so a link is
 * accepted only when it points at a file that same customer uploaded to our own media storage
 * (folder {@code reviews/{userId}/}), never at an outside site.
 *
 * Same rules in review-service and services-service: keep the two copies in step.
 */
@Component
public class ReviewMediaPolicy {

    public static final int MAX_PHOTOS = 10;
    public static final int MAX_VIDEOS = 2;

    private static final Set<String> PHOTO_EXT = Set.of("jpg", "jpeg", "png", "webp");
    private static final Set<String> VIDEO_EXT = Set.of("mp4", "mov", "webm");

    private final Set<String> allowedHosts;

    public ReviewMediaPolicy(
            @Value("${review.media.allowed-hosts:api.bhramankaro.com,localhost,d1pei2hufbgxoj.cloudfront.net}") String hosts) {
        this.allowedHosts = Arrays.stream(hosts.split(","))
                .map(h -> h.trim().toLowerCase(Locale.ROOT)).filter(h -> !h.isEmpty())
                .collect(Collectors.toSet());
    }

    /** Validated photo links as stored (comma separated), or null when there are none. */
    public String photos(UUID userId, List<String> urls) {
        return check(userId, urls, MAX_PHOTOS, PHOTO_EXT, "photos");
    }

    /** Validated video links as stored (comma separated), or null when there are none. */
    public String videos(UUID userId, List<String> urls) {
        return check(userId, urls, MAX_VIDEOS, VIDEO_EXT, "videos");
    }

    /** Stored value back to a list (empty when none). */
    public static List<String> split(String stored) {
        return stored == null || stored.isBlank() ? List.of() : Arrays.asList(stored.split(","));
    }

    private String check(UUID userId, List<String> urls, int max, Set<String> extensions, String what) {
        if (urls == null) return null;
        List<String> clean = urls.stream().filter(Objects::nonNull).map(String::trim)
                .filter(u -> !u.isEmpty()).distinct().toList();
        if (clean.isEmpty()) return null;
        if (clean.size() > max) {
            throw new IllegalArgumentException("You can add up to " + max + " " + what + " to a review");
        }
        for (String url : clean) {
            if (!isOwnUpload(userId, url, extensions)) {
                throw new IllegalArgumentException("One of the " + what + " could not be added. Please upload it again");
            }
        }
        return String.join(",", clean);
    }

    private boolean isOwnUpload(UUID userId, String url, Set<String> extensions) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            return false;
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean schemeOk = "https".equals(uri.getScheme())
                || ("http".equals(uri.getScheme()) && "localhost".equals(host));
        if (!schemeOk || !allowedHosts.contains(host) || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null) {
            return false;
        }
        String folder = "/reviews/" + userId + "/";
        String path = uri.getRawPath();
        // Local storage serves under /api/v1/media/files/; the S3 bucket / CDN serves the key at the root.
        String localPrefix = "/api/v1/media/files" + folder;
        String file;
        if (path.startsWith(localPrefix)) file = path.substring(localPrefix.length());
        else if (path.startsWith(folder)) file = path.substring(folder.length());
        else return false;
        int dot = file.lastIndexOf('.');
        return file.matches("[A-Za-z0-9-]+\\.[a-z0-9]+")
                && extensions.contains(file.substring(dot + 1));
    }
}
