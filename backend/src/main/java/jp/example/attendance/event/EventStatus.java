package jp.example.attendance.event;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

public enum EventStatus {
  UPCOMING("upcoming"),
  IN_PROGRESS("in_progress"),
  ENDED("ended");

  private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
  private final String value;

  EventStatus(String value) {
    this.value = value;
  }

  public static LocalDate today(Clock clock) {
    return LocalDate.ofInstant(clock.instant(), TOKYO);
  }

  public static EventStatus on(LocalDate startDate, LocalDate endDate, LocalDate today) {
    if (today.isBefore(startDate)) return UPCOMING;
    if (today.isAfter(endDate)) return ENDED;
    return IN_PROGRESS;
  }

  public String value() {
    return value;
  }
}
