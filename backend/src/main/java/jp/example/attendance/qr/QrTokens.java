package jp.example.attendance.qr;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class QrTokens {
  private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{22}");
  private static final String HMAC = "HmacSHA256";
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Encoder STANDARD_ENCODER = Base64.getEncoder();
  private static final Base64.Decoder STANDARD_DECODER = Base64.getDecoder();
  private final SecretKeySpec key;

  QrTokens(@Value("${attendance.qr.key:${ATTENDANCE_DEV_QR_KEY:}}") String configuredKey) {
    byte[] bytes = decodeKey(configuredKey);
    key = new SecretKeySpec(bytes, HMAC);
  }

  private static byte[] decodeKey(String configuredKey) {
    if (configuredKey != null && !configuredKey.isBlank()) {
      try {
        byte[] standard = STANDARD_DECODER.decode(configuredKey);
        if (standard.length == 32
            && STANDARD_ENCODER.encodeToString(standard).equals(configuredKey)) return standard;
      } catch (IllegalArgumentException ignored) {
        // Development keys may use unpadded base64url; Render generates padded standard base64.
      }
      try {
        byte[] url = Base64.getUrlDecoder().decode(configuredKey);
        if (url.length == 32 && ENCODER.encodeToString(url).equals(configuredKey)) return url;
      } catch (IllegalArgumentException ignored) {
        // The same generic configuration error applies to missing and malformed keys.
      }
    }
    throw new IllegalStateException("Set the QR signing key to a base64-encoded 32-byte value.");
  }

  public static boolean isWellFormed(String token) {
    return token != null && FORMAT.matcher(token).matches();
  }

  public String forOffice(long revision, UUID nonce) {
    return sign("attendance-qr:v1:" + revision + ":" + nonce);
  }

  public String forEvent(UUID occurrence, long revision, UUID nonce) {
    return sign("event-qr:v1:" + occurrence + ":" + revision + ":" + nonce);
  }

  private String sign(String message) {
    try {
      Mac mac = Mac.getInstance(HMAC);
      mac.init(key);
      return ENCODER.encodeToString(
          Arrays.copyOf(mac.doFinal(message.getBytes(StandardCharsets.US_ASCII)), 16));
    } catch (GeneralSecurityException error) {
      throw new IllegalStateException("Could not compute the QR.", error);
    }
  }

  public static boolean matches(String expected, String candidate) {
    return MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.US_ASCII),
        candidate.getBytes(StandardCharsets.US_ASCII));
  }
}
