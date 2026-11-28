package com.safar.media.service;

/**
 * Object storage abstraction. Two implementations:
 * <ul>
 *   <li>{@link S3StorageGateway} — AWS S3, or any S3-compatible open-source store
 *       (MinIO, Garage, Ceph RGW) when {@code aws.s3.endpoint} is set.</li>
 *   <li>{@link LocalStorageGateway} — files on the media-service's local disk,
 *       served back through {@code /api/v1/media/files/**}.</li>
 * </ul>
 * {@link StorageRouter} picks one per request.
 */
public interface StorageGateway {

    /** "local" or "s3" — for logs / responses. */
    String name();

    /** URL the browser can PUT the file bytes to directly, valid for ~15 minutes. */
    String generatePresignedUrl(String key, String contentType);

    byte[] download(String key);

    void upload(String key, byte[] data, String contentType);

    /** URL where the stored object can be read back. */
    String publicUrl(String key);
}
