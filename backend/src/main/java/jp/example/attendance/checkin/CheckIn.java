package jp.example.attendance.checkin;

import java.time.Instant;
import java.time.LocalDate;

public record CheckIn(LocalDate date, Instant checkedAt) {
  public record Result(CheckIn checkIn, boolean created) {}
}
