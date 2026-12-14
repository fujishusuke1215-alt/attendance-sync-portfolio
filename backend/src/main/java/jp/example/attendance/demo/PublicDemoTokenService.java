package jp.example.attendance.demo;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("public-demo")
public class PublicDemoTokenService {
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
  private static final Base64.Encoder STANDARD_ENCODER = Base64.getEncoder();
  private static final Base64.Decoder STANDARD_DECODER = Base64.getDecoder();
  private final SecretKeySpec key;

  PublicDemoTokenService(@Value("${ATTENDANCE_DEMO_TOKEN_KEY:}") String configuredKey) {
    byte[] bytes = decodeKey(configuredKey);
    key = new SecretKeySpec(bytes, "HmacSHA256");
  }

  private static byte[] decodeKey(String configuredKey) {
    if (configuredKey != null && !configuredKey.isBlank()) {
      try {
        byte[] standard = STANDARD_DECODER.decode(configuredKey);
        if (standard.length == 32
            && STANDARD_ENCODER.encodeToString(standard).equals(configuredKey)) return standard;
      } catch (IllegalArgumentException ignored) {
        // Render generates padded standard base64; local test keys may be base64url.
      }
      try {
        byte[] url = DECODER.decode(configuredKey);
        if (url.length == 32 && ENCODER.encodeToString(url).equals(configuredKey)) return url;
      } catch (IllegalArgumentException ignored) {
        // Report one generic configuration error below.
      }
    }
    throw new IllegalStateException(
        "Set ATTENDANCE_DEMO_TOKEN_KEY to a base64-encoded 32-byte value.");
  }

  public String issue(UUID workspaceId, String employee) {
    String payload = workspaceId + "|" + employee;
    String encoded = ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    return encoded + "." + sign(encoded);
  }

  public VerifiedToken verify(String token) {
    if (token == null || token.length() > 256) return null;
    String[] parts = token.split("\\.", -1);
    if (parts.length != 2
        || !MessageDigest.isEqual(
            sign(parts[0]).getBytes(StandardCharsets.US_ASCII),
            parts[1].getBytes(StandardCharsets.US_ASCII))) {
      return null;
    }
    try {
      String[] claims =
          new String(DECODER.decode(parts[0]), StandardCharsets.UTF_8).split("\\|", -1);
      if (claims.length != 2 || !DemoAccountDirectory.contains(claims[1])) return null;
      return new VerifiedToken(UUID.fromString(claims[0]), claims[1]);
    } catch (IllegalArgumentException invalidToken) {
      return null;
    }
  }

  private String sign(String value) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      return ENCODER.encodeToString(mac.doFinal(value.getBytes(StandardCharsets.US_ASCII)));
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("Could not sign the demo identity.", exception);
    }
  }

  public record VerifiedToken(UUID workspaceId, String employee) {}
}
