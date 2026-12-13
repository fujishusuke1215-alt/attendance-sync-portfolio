package jp.example.attendance.identity;

import java.util.Locale;
import java.util.regex.Pattern;

public final class CorporateEmail {
  private static final Pattern FORMAT = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

  private CorporateEmail() {}

  public static String normalize(String email) {
    if (email == null) return null;
    String normalized = email.trim().toLowerCase(Locale.ROOT);
    if (normalized.isEmpty()
        || normalized.length() > 320
        || !FORMAT.matcher(normalized).matches()) {
      return null;
    }
    return normalized;
  }
}
