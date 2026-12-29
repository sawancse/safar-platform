package com.safar.media.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Stores media on the media-service's local disk.
 *
 * Presign emulation: {@link #generatePresignedUrl} returns
 * {@code {base}/api/v1/media/local-upload/{key}?exp=..&sig=..} — an HMAC-signed,
 * 15-minute URL the browser PUTs to without a JWT, exactly like an S3 presigned
 * URL, so the frontends need no changes. Files are read back from
 * {@code {base}/api/v1/media/files/{key}}.
 */
@Component
@Slf4j
public class LocalStorageGateway implements StorageGateway {

    public static final String UPLOAD_PATH = "/api/v1/media/local-upload/";
    public static final String FILES_PATH  = "/api/v1/media/files/";
    private static final String CONTENT_TYPE_SUFFIX = ".__ct";
    private static final long PRESIGN_TTL_SECONDS = 15 * 60;
    public static final String RENTAL_PHOTOS = "rental-photos";
    /** Identity documents, face videos, bank proofs and rental photos: only opened with a short-lived signed link. */
    private static final Set<String> PRIVATE_FOLDERS = Set.of("kyc", "host-kyc", "vendor-kyc", RENTAL_PHOTOS);
    /** Plain names only: the disk may ignore case, so "KYC/.." must not pass as a public folder. */
    private static final Pattern FOLDER_NAME = Pattern.compile("[a-z0-9_-]+");
    static final long PRIVATE_LINK_TTL_SECONDS = 15 * 60;

    private final Path root;
    private final String publicBaseUrl;
    private final byte[] signingKey;

    public LocalStorageGateway(
            @Value("${media.storage.local-dir:./uploads/media}") String localDir,
            @Value("${media.storage.public-base-url:http://localhost:8080}") String publicBaseUrl,
            @Value("${media.storage.signing-secret:${jwt.secret}}") String signingSecret) {
        this.root = Path.of(localDir).toAbsolutePath().normalize();
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
        this.signingKey = signingSecret.getBytes(StandardCharsets.UTF_8);
        log.info("Local media storage root: {} (served at {}{})", root, this.publicBaseUrl, FILES_PATH);
    }

    @Override
    public String name() {
        return "local";
    }

    @Override
    public String generatePresignedUrl(String key, String contentType) {
        resolve(key); // validate early
        long exp = Instant.now().getEpochSecond() + PRESIGN_TTL_SECONDS;
        return publicBaseUrl + UPLOAD_PATH + encodePath(key) + "?exp=" + exp + "&sig=" + sign(key, exp);
    }

    /** True when the signature matches and the URL has not expired. */
    public boolean verify(String key, long exp, String sig) {
        if (sig == null || exp < Instant.now().getEpochSecond()) return false;
        return MessageDigest.isEqual(
                sign(key, exp).getBytes(StandardCharsets.UTF_8),
                sig.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public byte[] download(String key) {
        try {
            return Files.readAllBytes(resolve(key));
        } catch (NoSuchFileException e) {
            throw new IllegalArgumentException("File not found: " + key);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void upload(String key, byte[] data, String contentType) {
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, data);
            if (contentType != null && !contentType.isBlank()) {
                Files.writeString(target.resolveSibling(target.getFileName() + CONTENT_TYPE_SUFFIX), contentType);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Streams to disk without holding the whole file in memory (videos; the service runs on a small heap). */
    public void upload(String key, java.io.InputStream in, String contentType) {
        Path target = resolve(key);
        try (in) {
            Files.createDirectories(target.getParent());
            Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if (contentType != null && !contentType.isBlank()) {
                Files.writeString(target.resolveSibling(target.getFileName() + CONTENT_TYPE_SUFFIX), contentType);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String publicUrl(String key) {
        return publicBaseUrl + FILES_PATH + encodePath(key);
    }

    /** True when the file needs a signed link to be read. Unusual folder names count as private. */
    public boolean isPrivate(String key) {
        String folder = root.relativize(resolve(key)).getName(0).toString();
        return !FOLDER_NAME.matcher(folder).matches() || PRIVATE_FOLDERS.contains(folder);
    }

    /** Files are stored as {folder}/{userId}/{file}: the person who uploaded this one. */
    public boolean isOwner(String key, String userId) {
        Path p = root.relativize(resolve(key));
        return userId != null && p.getNameCount() >= 3 && p.getName(1).toString().equals(userId);
    }

    /** Link that opens a private file for 15 minutes. */
    public String privateLink(String key) {
        long exp = Instant.now().getEpochSecond() + PRIVATE_LINK_TTL_SECONDS;
        return publicUrl(key) + "?exp=" + exp + "&sig=" + sign(readKey(key), exp);
    }

    public boolean verifyRead(String key, Long exp, String sig) {
        return exp != null && verify(readKey(key), exp, sig);
    }

    /** Keeps read and upload signatures apart: a link to view a file must not allow replacing it. */
    private static String readKey(String key) {
        return "read|" + key;
    }

    /** On-disk path of a stored file (validated), so it can be streamed with HTTP Range support. */
    public Path path(String key) {
        return resolve(key);
    }

    public boolean exists(String key) {
        Path p = resolve(key);
        return Files.isRegularFile(p);
    }

    public String contentType(String key) {
        Path p = resolve(key);
        Path ct = p.resolveSibling(p.getFileName() + CONTENT_TYPE_SUFFIX);
        try {
            if (Files.exists(ct)) return Files.readString(ct).trim();
        } catch (IOException ignored) {
            // fall through to guess
        }
        String guessed = URLConnection.guessContentTypeFromName(p.getFileName().toString());
        return guessed != null ? guessed : "application/octet-stream";
    }

    /** Resolves a storage key under the root, rejecting traversal and absolute paths. */
    Path resolve(String key) {
        if (key == null || key.isBlank() || key.contains("\\") || key.startsWith("/")
                || key.endsWith(CONTENT_TYPE_SUFFIX)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root) || p.equals(root)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return p;
    }

    private String sign(String key, long exp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((key + "|" + exp).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC signing failed", e);
        }
    }

    private static String encodePath(String key) {
        return Arrays.stream(key.split("/"))
                .map(s -> URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"))
                .collect(Collectors.joining("/"));
    }
}
