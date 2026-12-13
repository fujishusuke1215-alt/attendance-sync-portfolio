package jp.example.attendance.web;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

public final class AttendanceDates {
  private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
  private static final Pattern DATE_FORMAT = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

  private AttendanceDates() {}

  public static LocalDate today(Clock clock) {
    return LocalDate.ofInstant(clock.instant(), TOKYO);
  }

  public static LocalDate throughToday(String date, LocalDate today) {
    if (date == null || !DATE_FORMAT.matcher(date).matches()) throw invalidDate();
    try {
      LocalDate parsed = LocalDate.parse(date);
      if (parsed.getYear() == 0 || parsed.isAfter(today)) throw invalidDate();
      return parsed;
    } catch (DateTimeParseException e) {
      throw invalidDate();
    }
  }

  private static ErrorResponseException invalidDate() {
    var status = HttpStatus.BAD_REQUEST;
    return new ErrorResponseException(
        status,
        ApiProblems.create(status, "invalid_date", "Choose a valid date through today in Japan."),
        null);
  }
}
