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
  private final SecretKeySpec key;

  QrTokens(@Value("${ATTENDANCE_DEV_QR_KEY:}") String configuredKey) {
    byte[] bytes;
    try {
      bytes = Base64.getUrlDecoder().decode(configuredKey);
    } catch (IllegalArgumentException invalidKey) {
      throw new IllegalStateException("Set ATTENDANCE_DEV_QR_KEY to 32 base64url-encoded bytes.");
    }
    if (bytes.length != 32 || !ENCODER.encodeToString(bytes).equals(configuredKey)) {
      throw new IllegalStateException("Set ATTENDANCE_DEV_QR_KEY to 32 base64url-encoded bytes.");
    }
    key = new SecretKeySpec(bytes, HMAC);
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
