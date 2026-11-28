package com.safar.media.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.URI;
import java.time.Duration;

/**
 * AWS S3 — or any S3-compatible open-source bucket (MinIO etc.) when
 * {@code aws.s3.endpoint} is set (e.g. http://localhost:9000, path-style=true).
 * Clients are built lazily so a local-only setup never touches AWS credentials.
 */
@Component
public class S3StorageGateway implements StorageGateway {

    private final String region;
    private final String accessKey;
    private final String secretKey;
    private final String bucket;
    private final String endpoint;
    private final boolean pathStyle;
    private final String cdnDomain;
    private final String publicBaseUrl;

    private volatile S3Client s3Client;
    private volatile S3Presigner presigner;

    public S3StorageGateway(
            @Value("${aws.s3.region}") String region,
            @Value("${aws.s3.access-key:}") String accessKey,
            @Value("${aws.s3.secret-key:}") String secretKey,
            @Value("${aws.s3.bucket}") String bucket,
            @Value("${aws.s3.endpoint:}") String endpoint,
            @Value("${aws.s3.path-style:false}") boolean pathStyle,
            @Value("${aws.cloudfront.domain:}") String cdnDomain,
            @Value("${aws.s3.public-base-url:}") String publicBaseUrl) {
        this.region = region;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.bucket = bucket;
        this.endpoint = endpoint;
        this.pathStyle = pathStyle;
        this.cdnDomain = cdnDomain;
        this.publicBaseUrl = publicBaseUrl;
    }

    @Override
    public String name() {
        return isBlank(endpoint) ? "s3" : "s3-compatible";
    }

    @Override
    public String generatePresignedUrl(String key, String contentType) {
        PutObjectRequest objectRequest = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType)
                .build();
        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .signatureDuration(Duration.ofMinutes(15))
                .putObjectRequest(objectRequest)
                .build();
        return presigner().presignPutObject(presignRequest).url().toString();
    }

    @Override
    public byte[] download(String key) {
        return client().getObjectAsBytes(
                GetObjectRequest.builder().bucket(bucket).key(key).build()
        ).asByteArray();
    }

    @Override
    public void upload(String key, byte[] data, String contentType) {
        client().putObject(
                PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .cacheControl("public, max-age=31536000")
                        .build(),
                RequestBody.fromBytes(data));
    }

    @Override
    public String publicUrl(String key) {
        if (!isBlank(publicBaseUrl)) return stripSlash(publicBaseUrl) + "/" + key;
        if (!isBlank(cdnDomain))     return "https://" + cdnDomain + "/" + key;
        if (!isBlank(endpoint))      return stripSlash(endpoint) + "/" + bucket + "/" + key;
        return "https://" + bucket + ".s3." + region + ".amazonaws.com/" + key;
    }

    // ── lazy clients ─────────────────────────────────────────

    private S3Client client() {
        if (s3Client == null) {
            synchronized (this) {
                if (s3Client == null) {
                    var b = S3Client.builder()
                            .region(Region.of(region))
                            .credentialsProvider(credentials())
                            .serviceConfiguration(s3Config());
                    if (!isBlank(endpoint)) b.endpointOverride(URI.create(endpoint));
                    s3Client = b.build();
                }
            }
        }
        return s3Client;
    }

    private S3Presigner presigner() {
        if (presigner == null) {
            synchronized (this) {
                if (presigner == null) {
                    var b = S3Presigner.builder()
                            .region(Region.of(region))
                            .credentialsProvider(credentials())
                            .serviceConfiguration(s3Config());
                    if (!isBlank(endpoint)) b.endpointOverride(URI.create(endpoint));
                    presigner = b.build();
                }
            }
        }
        return presigner;
    }

    private S3Configuration s3Config() {
        return S3Configuration.builder().pathStyleAccessEnabled(pathStyle).build();
    }

    private AwsCredentialsProvider credentials() {
        if (!isBlank(accessKey) && !isBlank(secretKey)) {
            return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
        }
        return DefaultCredentialsProvider.create();
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    private static String stripSlash(String s) { return s.endsWith("/") ? s.substring(0, s.length() - 1) : s; }
}
