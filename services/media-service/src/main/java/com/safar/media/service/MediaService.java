package com.safar.media.service;

import com.safar.media.dto.ConfirmUploadRequest;
import com.safar.media.dto.PresignResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class MediaService {

    private final StorageRouter storage;
    private final ImageResizeService imageResizeService;
    private final KafkaTemplate<String, String> kafka;

    /** Server-side upload: receive bytes from browser, store them, return the public URL. Avoids browser→S3 CORS. */
    public String uploadGeneric(String folder, MultipartFile file, UUID userId) throws IOException {
        String contentType = file.getContentType() != null ? file.getContentType() : "image/jpeg";
        String ext = contentType.contains("/") ? contentType.split("/")[1] : "jpg";
        if ("quicktime".equals(ext)) ext = "mov";
        String key = folder + "/" + userId + "/" + System.currentTimeMillis() + "." + ext;
        StorageGateway gw = storage.current();
        if (gw instanceof LocalStorageGateway local) {
            local.upload(key, file.getInputStream(), contentType);
        } else {
            gw.upload(key, file.getBytes(), contentType);
        }
        log.info("Uploaded {} via {} storage", key, gw.name());
        return gw.publicUrl(key);
    }

    public PresignResponse generatePresignedUrl(String mediaType, String contentType, UUID listingId) {
        UUID mediaId = UUID.randomUUID();
        String key = "listings/" + listingId + "/" + mediaType.toLowerCase() + "/" + mediaId;

        StorageGateway gw = storage.current();
        String uploadUrl = gw.generatePresignedUrl(key, contentType);
        return new PresignResponse(mediaId, uploadUrl, key, gw.publicUrl(key));
    }

    public void confirmUpload(ConfirmUploadRequest request) {
        if ("VIDEO".equalsIgnoreCase(request.mediaType()) && request.durationSeconds() < 60) {
            throw new IllegalArgumentException("Listing videos must be at least 60 seconds");
        }

        // AI moderation stub — in production: AWS Rekognition
        String moderationStatus = "APPROVED";

        StorageGateway gw = storage.current();
        String cdnUrl = gw.publicUrl(request.s3Key());

        // Generate resized thumbnail for photos
        String thumbUrl = "";
        if ("PHOTO".equalsIgnoreCase(request.mediaType()) && imageResizeService.isEnabled()) {
            String result = imageResizeService.resize(request.s3Key(), gw);
            if (result != null) {
                thumbUrl = result;
            }
        }

        String event = """
                {"mediaId":"%s","listingId":"%s","s3Key":"%s","type":"%s","moderationStatus":"%s","cdnUrl":"%s","thumbUrl":"%s"}
                """.formatted(
                request.mediaId(), request.listingId(),
                request.s3Key(), request.mediaType(), moderationStatus, cdnUrl, thumbUrl);

        kafka.send("media.uploaded", request.listingId().toString(), event.strip());
        log.info("Media {} confirmed and moderated: {} (storage={}, resize={})", request.mediaId(), moderationStatus,
                gw.name(), imageResizeService.isEnabled() && "PHOTO".equalsIgnoreCase(request.mediaType()));
    }
}
