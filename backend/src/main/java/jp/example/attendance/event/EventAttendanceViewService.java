package jp.example.attendance.event;

import java.io.Serial;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class EventAttendanceViewService {
  private final EventRepository events;
  private final EventAttendanceViewRepository attendance;

  EventAttendanceViewService(EventRepository events, EventAttendanceViewRepository attendance) {
    this.events = events;
    this.attendance = attendance;
  }

  public EventAttendanceView.Catalog catalog(UUID actor, LocalDate today) {
    requireOrganizer(actor);
    var counts = attendance.attendeeCounts(today);
    var series = new LinkedHashMap<UUID, EventAttendanceView.Series>();
    for (var row : events.list()) {
      var group =
          series.computeIfAbsent(
              row.seriesId(),
              id -> new EventAttendanceView.Series(id, row.seriesName(), new ArrayList<>()));
      var occurrence = row.occurrence();
      if (occurrence != null) {
        group
            .occurrences()
            .add(
                new EventAttendanceView.CatalogOccurrence(
                    occurrence.id(),
                    occurrence.name(),
                    occurrence.startDate(),
                    occurrence.endDate(),
                    counts.getOrDefault(occurrence.id(), 0)));
      }
    }
    return new EventAttendanceView.Catalog(
        today, List.copyOf(series.values()), attendance.hiddenSeriesForExport());
  }

  public EventAttendanceView.Daily day(UUID actor, UUID id, LocalDate date) {
    var entry = requireDay(actor, id, date);
    return new EventAttendanceView.Daily(
        date,
        new EventAttendanceView(
            id, entry.occurrence().name(), entry.seriesName(), attendance.forOccurrence(id, date)));
  }

  public List<EventAttendanceCsv.Row> exportRows(UUID actor, UUID id, LocalDate date) {
    requireDay(actor, id, date);
    return attendance.exportForDay(id, date).forDay(id, date);
  }

  public SeriesReport exportSeries(UUID actor, UUID series, LocalDate today) {
    requireOrganizer(actor);
    if (!events.seriesExists(series)) throw new Rejected(Reason.SERIES_MISSING);
    return new SeriesReport(
        events.exportOccurrences(series, today), attendance.exportForSeries(series, today));
  }

  private EventRepository.SeriesOccurrence requireDay(UUID actor, UUID id, LocalDate date) {
    requireOrganizer(actor);
    var entry = events.findOccurrence(id).orElseThrow(() -> new Rejected(Reason.MISSING));
    var occurrence = entry.occurrence();
    if (date.isBefore(occurrence.startDate()) || date.isAfter(occurrence.endDate())) {
      throw new Rejected(Reason.OUTSIDE_PERIOD);
    }
    return entry;
  }

  private void requireOrganizer(UUID actor) {
    if (!attendance.canViewAll(actor)) throw new Rejected(Reason.DENIED);
  }

  enum Reason {
    DENIED,
    MISSING,
    SERIES_MISSING,
    OUTSIDE_PERIOD
  }

  record SeriesReport(
      List<EventRepository.Occurrence> occurrences, EventAttendanceExport attendance) {}

  static final class Rejected extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;
    private final Reason reason;

    Rejected(Reason reason) {
      this.reason = reason;
    }

    Reason reason() {
      return reason;
    }
  }
}
