package jp.example.attendance.event;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record EventAttendanceView(
    UUID occurrenceId, String occurrenceName, String seriesName, List<Attendee> attendees) {
  record Catalog(LocalDate today, List<Series> series, List<SeriesSummary> hiddenSeries) {}

  record SeriesSummary(UUID id, String name) {}

  record Series(UUID id, String name, List<CatalogOccurrence> occurrences) {}

  record CatalogOccurrence(
      UUID id, String name, LocalDate startDate, LocalDate endDate, int todayAttendeeCount) {}

  record Daily(LocalDate date, EventAttendanceView event) {}

  public record Attendee(
      UUID employeeId, String displayName, List<String> departments, Instant recordedAt) {}
}
