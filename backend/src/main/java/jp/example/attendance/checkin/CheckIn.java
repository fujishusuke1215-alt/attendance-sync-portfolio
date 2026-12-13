package jp.example.attendance.checkin;

import java.time.Instant;
import java.time.LocalDate;

record CheckIn(LocalDate date, Instant checkedAt) {
  record Result(CheckIn checkIn, boolean created) {}
}
