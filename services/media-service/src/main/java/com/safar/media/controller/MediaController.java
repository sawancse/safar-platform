package com.safar.media.controller;

import com.safar.media.dto.ConfirmUploadRequest;
import com.safar.media.dto.PresignResponse;
import com.safar.media.service.LocalStorageGateway;
import com.safar.media.service.MediaService;
import com.safar.media.service.StorageGateway;
import com.safar.media.service.StorageRouter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/media")
@RequiredArgsConstructor
public class MediaController {

    private final MediaService mediaService;
    private final StorageRouter storage;

    @PostMapping("/upload/presign")
    public ResponseEntity<PresignResponse> presign(
            @RequestParam String mediaType,
            @RequestParam String contentType,
            @RequestParam UUID listingId) {
        PresignResponse resp = mediaService.generatePresignedUrl(mediaType, contentType, listingId);
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/upload/confirm")
    public ResponseEntity<Void> confirm(@Valid @RequestBody ConfirmUploadRequest request) {
        mediaService.confirmUpload(request);
        return ResponseEntity.ok().build();
    }

    /** Presign upload for KYC documents (Aadhaar, PAN, Selfie) */
    @PostMapping("/upload/kyc-presign")
    public ResponseEntity<Map<String, String>> kycPresign(
            @RequestParam String docType,
            @RequestParam String contentType,
            @RequestHeader("X-User-Id") UUID userId) {
        String key = "kyc/" + userId + "/" + docType + "-" + System.currentTimeMillis()
                + "." + contentType.split("/")[1];
        return ResponseEntity.ok(presignFor(key, contentType));
    }

    /** Presign upload for user avatar / profile picture */
    @PostMapping("/upload/avatar-presign")
    public ResponseEntity<Map<String, String>> avatarPresign(
            @RequestParam String contentType,
            @RequestHeader("X-User-Id") UUID userId) {
        String ext = contentType.contains("/") ? contentType.split("/")[1] : "jpg";
        String key = "avatars/" + userId + "/avatar-" + System.currentTimeMillis() + "." + ext;
        return ResponseEntity.ok(presignFor(key, contentType));
    }

    /** Presign upload for chat attachments */
    @PostMapping("/upload/chat-presign")
    public ResponseEntity<Map<String, String>> chatPresign(
            @RequestParam String contentType,
            @RequestParam String fileName,
            @RequestHeader("X-User-Id") UUID userId) {
        String ext = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.')) : "";
        String key = "chat/" + userId + "/" + System.currentTimeMillis() + "-"
                + UUID.randomUUID().toString().substring(0, 8) + ext;
        return ResponseEntity.ok(presignFor(key, contentType));
    }

    /** Server-side proxy upload — browser sends file here, we store it, return the public URL.
     *  Avoids browser→S3 CORS issues entirely. */
    @PostMapping(value = "/upload/generic", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> uploadGeneric(
            @RequestParam String folder,
            @RequestPart("file") MultipartFile file,
            @RequestHeader("X-User-Id") UUID userId) throws IOException {
        String publicUrl = mediaService.uploadGeneric(folder, file, userId);
        return ResponseEntity.ok(Map.of("publicUrl", publicUrl));
    }

    /** Generic presign for builder projects, sale properties, etc. */
    @PostMapping("/upload/generic-presign")
    public ResponseEntity<Map<String, String>> genericPresign(
            @RequestParam String folder,
            @RequestParam String contentType,
            @RequestHeader("X-User-Id") UUID userId) {
        String ext = contentType.contains("/") ? contentType.split("/")[1] : "jpg";
        String key = folder + "/" + userId + "/" + System.currentTimeMillis() + "." + ext;
        return ResponseEntity.ok(presignFor(key, contentType));
    }

    // ── Local-disk storage endpoints (used when X-Storage-Local / media.storage.local = true) ──

    /** Target of local "presigned" URLs. Auth is the HMAC signature, not a JWT (mirrors S3 presign). */
    @PutMapping("/local-upload/**")
    public ResponseEntity<Void> localUpload(
            HttpServletRequest request,
            @RequestParam long exp,
            @RequestParam String sig,
            @RequestHeader(value = "Content-Type", required = false) String contentType,
            @RequestBody(required = false) byte[] body) {
        LocalStorageGateway local = storage.local();
        String key = keyFrom(request, LocalStorageGateway.UPLOAD_PATH);
        if (!local.verify(key, exp, sig)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (body == null || body.length == 0) {
            return ResponseEntity.badRequest().build();
        }
        local.upload(key, body, contentType);
        return ResponseEntity.ok().build();
    }

    /** Serves files from local-disk storage. Returned as a Resource so Spring streams it and
     *  answers Range requests (206) — needed for video seeking, and Safari won't play video without it. */
    @GetMapping("/files/**")
    public ResponseEntity<Resource> localFile(HttpServletRequest request,
                                              @RequestParam(required = false) Long exp,
                                              @RequestParam(required = false) String sig) {
        LocalStorageGateway local = storage.local();
        String key = keyFrom(request, LocalStorageGateway.FILES_PATH);
        boolean restricted = local.isPrivate(key);
        if (restricted && !local.verifyRead(key, exp, sig)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }
        if (!local.exists(key)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(local.contentType(key)))
                .cacheControl(restricted ? CacheControl.noStore().cachePrivate()
                        : CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(local.path(key)));
    }

    /** Short-lived link to a private file, for the person who uploaded it or an admin. */
    @PostMapping("/private-link")
    public ResponseEntity<Map<String, String>> privateLink(@RequestBody Map<String, String> body, Authentication auth) {
        String url = body.get("url");
        int idx = url == null ? -1 : url.indexOf(LocalStorageGateway.FILES_PATH);
        if (idx < 0) throw new IllegalArgumentException("Not a stored file");
        String path = url.substring(idx + LocalStorageGateway.FILES_PATH.length()).split("[?#]", 2)[0];
        String key = URLDecoder.decode(path, StandardCharsets.UTF_8);
        LocalStorageGateway local = storage.local();
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        if (!admin && !local.isOwner(key, auth.getName())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("url", local.privateLink(key)));
    }

    // ── helpers ─────────────────────────────────────────────

    private Map<String, String> presignFor(String key, String contentType) {
        StorageGateway gw = storage.current();
        String uploadUrl = gw.generatePresignedUrl(key, contentType);
        // S3 keeps its previous behaviour (presigned URL minus the query = object URL);
        // local storage reads back through /files/**.
        String publicUrl = gw instanceof LocalStorageGateway ? gw.publicUrl(key) : uploadUrl.split("\\?")[0];
        return Map.of("uploadUrl", uploadUrl, "publicUrl", publicUrl, "key", key, "storage", gw.name());
    }

    private static String keyFrom(HttpServletRequest request, String prefix) {
        String uri = request.getRequestURI();
        int idx = uri.indexOf(prefix);
        if (idx < 0) throw new IllegalArgumentException("Invalid storage key");
        return URLDecoder.decode(uri.substring(idx + prefix.length()), StandardCharsets.UTF_8);
    }
}
