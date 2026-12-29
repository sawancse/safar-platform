package com.safar.media.controller;

import com.safar.media.service.LocalStorageGateway;
import com.safar.media.service.StorageRouter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Photos of rented items, for services-service only (the gateway refuses /internal paths). That service
 * decides who may add and see them; here they are stored privately and opened with 15-minute links.
 */
@RestController
@RequestMapping("/api/v1/internal/media/rental-photos")
@RequiredArgsConstructor
public class InternalPrivateFileController {

    static final String FOLDER = LocalStorageGateway.RENTAL_PHOTOS + "/";
    private static final int MAX_BYTES = 10 * 1024 * 1024;

    private final StorageRouter storage;

    @PostMapping("/{bookingId}")
    public ResponseEntity<Map<String, String>> store(@PathVariable UUID bookingId, @RequestBody byte[] photo) {
        String ext = imageType(photo);
        if (ext == null) throw new IllegalArgumentException("Please upload a JPG, PNG or WebP photo");
        if (photo.length > MAX_BYTES) throw new IllegalArgumentException("Photos must be under 10 MB");
        String key = FOLDER + bookingId + "/" + UUID.randomUUID() + "." + ext;
        storage.local().upload(key, photo, "image/" + ("jpg".equals(ext) ? "jpeg" : ext));
        return ResponseEntity.ok(Map.of("key", key));
    }

    @PostMapping("/links")
    public ResponseEntity<Map<String, String>> links(@RequestBody List<String> keys) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : keys) {
            if (!key.matches(FOLDER + "[0-9a-f-]{36}/[0-9a-f-]{36}\\.(jpg|png|webp)")) {
                throw new IllegalArgumentException("Not a rental photo");
            }
            out.put(key, storage.local().privateLink(key));
        }
        return ResponseEntity.ok(out);
    }

    /** By the file's first bytes: the name and type a browser sends prove nothing. */
    static String imageType(byte[] b) {
        if (b == null || b.length < 12) return null;
        if ((b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) return "jpg";
        if ((b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "webp";
        return null;
    }
}
