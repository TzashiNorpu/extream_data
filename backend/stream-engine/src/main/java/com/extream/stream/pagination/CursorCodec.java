package com.extream.stream.pagination;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;

/**
 * Opaque, HMAC-SHA256 tamper-resistant composite cursor codec for (timestamp, id) Keyset pagination.
 */
public class CursorCodec {

    private static final String HMAC_ALG = "HmacSHA256";
    private final byte[] secretBytes;

    public CursorCodec(String secret) {
        String effective = (secret == null || secret.isBlank()) ? "extream-default-cursor-secret-v1" : secret;
        this.secretBytes = effective.getBytes(StandardCharsets.UTF_8);
    }

    public String encode(LocalDateTime timestamp, long id) {
        long epochMillis = timestamp.toInstant(ZoneOffset.UTC).toEpochMilli();
        String payload = epochMillis + ":" + id;
        String sig = sign(payload);
        String combined = payload + "." + sig;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(combined.getBytes(StandardCharsets.UTF_8));
    }

    public CursorToken decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            int dot = decoded.lastIndexOf('.');
            if (dot <= 0) {
                throw new IllegalArgumentException("Malformed cursor");
            }
            String payload = decoded.substring(0, dot);
            String providedSig = decoded.substring(dot + 1);
            String expectedSig = sign(payload);
            if (!MessageDigest.isEqual(
                    providedSig.getBytes(StandardCharsets.UTF_8),
                    expectedSig.getBytes(StandardCharsets.UTF_8))) {
                throw new IllegalArgumentException("Invalid cursor signature");
            }
            String[] parts = payload.split(":");
            if (parts.length != 2) {
                throw new IllegalArgumentException("Malformed cursor payload");
            }
            long epochMillis = Long.parseLong(parts[0]);
            long id = Long.parseLong(parts[1]);
            LocalDateTime ts = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC);
            return new CursorToken(ts, id);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to decode cursor", e);
        }
    }

    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            // Compact 12-byte signature is plenty for cursor integrity while keeping URLs short
            byte[] shortSig = new byte[12];
            System.arraycopy(digest, 0, shortSig, 0, 12);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(shortSig);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC signing failed", e);
        }
    }

    public record CursorToken(LocalDateTime timestamp, long id) {}
}
