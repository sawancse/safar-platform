package com.safar.media.service;

import lombok.extern.slf4j.Slf4j;
import net.coobird.thumbnailator.Thumbnails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

@Service
@Slf4j
public class ImageResizeService {

    private final boolean enabled;
    private final int width;
    private final int height;
    private final double quality;
    private final long maxOriginalBytes;

    public ImageResizeService(
            @Value("${media.resize.enabled:true}") boolean enabled,
            @Value("${media.resize.width:720}") int width,
            @Value("${media.resize.height:480}") int height,
            @Value("${media.resize.quality:0.85}") double quality,
            @Value("${media.resize.max-original-bytes:15728640}") long maxOriginalBytes) {
        this.enabled = enabled;
        this.width = width;
        this.height = height;
        this.quality = quality;
        this.maxOriginalBytes = maxOriginalBytes;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Downloads the original image from the given storage, generates a single
     * resized variant, stores it alongside, and returns the variant's public URL.
     * Returns null if resize fails or is skipped.
     */
    public String resize(String originalS3Key, StorageGateway storage) {
        if (!enabled) {
            return null;
        }

        try {
            byte[] original = storage.download(originalS3Key);

            if (original.length > maxOriginalBytes) {
                log.warn("Image {} exceeds max size ({} bytes), skipping resize", originalS3Key, original.length);
                return null;
            }

            String basePath = originalS3Key.contains(".")
                    ? originalS3Key.substring(0, originalS3Key.lastIndexOf('.'))
                    : originalS3Key;
            String extension = originalS3Key.contains(".")
                    ? originalS3Key.substring(originalS3Key.lastIndexOf('.'))
                    : ".jpg";

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thumbnails.of(new ByteArrayInputStream(original))
                    .size(width, height)
                    .keepAspectRatio(true)
                    .outputQuality(quality)
                    .outputFormat("jpg")
                    .toOutputStream(out);

            byte[] resized = out.toByteArray();
            String variantKey = basePath + "_thumb" + extension;
            storage.upload(variantKey, resized, "image/jpeg");

            String variantUrl = storage.publicUrl(variantKey);
            log.info("Resized {} → {}x{} ({} bytes)", originalS3Key, width, height, resized.length);
            return variantUrl;
        } catch (Exception e) {
            log.error("Failed to resize {}: {}", originalS3Key, e.getMessage());
            return null;
        }
    }
}
