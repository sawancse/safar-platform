package com.safar.media.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Chooses the storage backend per request.
 *
 * <pre>
 *   X-Storage-Local: true   → local disk
 *   X-Storage-Local: false  → S3 / S3-compatible bucket (MinIO) per aws.s3.*
 *   header absent           → media.storage.local (env MEDIA_STORAGE_LOCAL)
 * </pre>
 *
 * The header is honoured only when {@code media.storage.allow-header-override}
 * is true (default true locally, false in prod) so clients can't redirect
 * production uploads.
 */
@Component
@Slf4j
public class StorageRouter {

    public static final String HEADER = "X-Storage-Local";

    private final LocalStorageGateway local;
    private final S3StorageGateway remote;
    private final boolean defaultLocal;
    private final boolean allowHeaderOverride;

    public StorageRouter(LocalStorageGateway local,
                         S3StorageGateway remote,
                         @Value("${media.storage.local:true}") boolean defaultLocal,
                         @Value("${media.storage.allow-header-override:true}") boolean allowHeaderOverride) {
        this.local = local;
        this.remote = remote;
        this.defaultLocal = defaultLocal;
        this.allowHeaderOverride = allowHeaderOverride;
        log.info("Media storage default={} (header {} override {})",
                defaultLocal ? "local" : remote.name(), HEADER, allowHeaderOverride ? "allowed" : "ignored");
    }

    /** Backend for the current request (falls back to the default outside a request). */
    public StorageGateway current() {
        return useLocal(currentHeader()) ? local : remote;
    }

    boolean useLocal(String headerValue) {
        if (allowHeaderOverride && headerValue != null) {
            String v = headerValue.trim();
            if (v.equalsIgnoreCase("true"))  return true;
            if (v.equalsIgnoreCase("false")) return false;
        }
        return defaultLocal;
    }

    public LocalStorageGateway local() {
        return local;
    }

    private static String currentHeader() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            return req.getHeader(HEADER);
        }
        return null;
    }
}
