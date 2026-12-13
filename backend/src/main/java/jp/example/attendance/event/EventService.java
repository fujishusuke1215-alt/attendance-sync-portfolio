package jp.example.attendance.event;

import java.io.Serial;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import jp.example.attendance.event.EventRepository.Occurrence;
import jp.example.attendance.identity.AdministratorAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class EventService {
  private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
  private static final Pattern EDIT_REVISION = Pattern.compile("0|[1-9][0-9]{0,18}");
  private static final Pattern NAME_PADDING = Pattern.compile("(?U)^\\s+|\\s+$");
  private final AdministratorAccess administrators;
  private final EventRepository repository;
  private final EventEditAudit audit;
  private final Clock clock;

  EventService(
      AdministratorAccess administrators,
      EventRepository repository,
      EventEditAudit audit,
      Clock clock) {
    this.administrators = administrators;
    this.repository = repository;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<SeriesView> list(UUID actor) {
    requireAdministrator(actor);
    LocalDate today = today();
    Map<UUID, SeriesView> series = new LinkedHashMap<>();
    for (var row : repository.list()) {
      var group =
          series.computeIfAbsent(
              row.seriesId(),
              id ->
                  new SeriesView(
                      id,
                      row.seriesName(),
                      new ArrayList<>(),
                      Long.toString(row.seriesRevision())));
      if (row.occurrence() != null) group.occurrences().add(view(row.occurrence(), today));
    }
    return List.copyOf(series.values());
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public SeriesView create(UUID actor, EventInput input) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    var fields = validated(input);
    var seriesId = repository.createSeries(fields.name(), actor);
    // The original creates the series and its first occurrence together.
    var occurrence =
        repository
            .addOccurrence(seriesId, fields.name(), fields.startDate(), fields.endDate(), actor)
            .orElseThrow();
    return new SeriesView(seriesId, fields.name(), List.of(view(occurrence, today())), "0");
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public OccurrenceView add(UUID actor, UUID seriesId, EventInput input) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    lockVisibleSeries(seriesId);
    var fields = validated(input);
    var occurrence =
        repository
            .addOccurrence(seriesId, fields.name(), fields.startDate(), fields.endDate(), actor)
            .orElseThrow();
    return view(occurrence, today());
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public SeriesNameView renameSeries(UUID actor, UUID seriesId, String name, String revision) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    var current = lockVisibleSeries(seriesId);
    checkRevision(current.editRevision(), revision);
    return saveSeriesName(actor, seriesId, current, checkedName(name));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public OccurrenceView edit(UUID actor, UUID id, EventInput input, String revision) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    // Visibility changes and QR issuance lock this same occurrence row; receipt takes a shared
    // lock.
    var row =
        repository.lockOccurrence(id).orElseThrow(() -> new Rejected(Reason.OCCURRENCE_NOT_FOUND));
    if (row.seriesHidden()) throw new Rejected(Reason.SERIES_HIDDEN);
    if (row.hidden()) throw new Rejected(Reason.HIDDEN);
    var current = row.occurrence();
    checkRevision(current.editRevision(), revision);
    var proposed = validated(input);
    LocalDate today = today();
    checkCurrentPeriod(current, proposed, today);
    return saveOccurrence(actor, row, proposed, today);
  }

  private void requireAdministrator(UUID actor) {
    if (!administrators.allows(actor)) throw new Rejected(Reason.ACCESS_DENIED);
  }

  private EventRepository.EditableSeries lockVisibleSeries(UUID id) {
    var series = repository.lockSeries(id).orElseThrow(() -> new Rejected(Reason.SERIES_NOT_FOUND));
    if (series.hidden()) throw new Rejected(Reason.SERIES_HIDDEN);
    return series;
  }

  private LocalDate today() {
    return EventStatus.today(clock);
  }

  private static OccurrenceView view(Occurrence occurrence, LocalDate today) {
    return new OccurrenceView(
        occurrence.id(),
        occurrence.name(),
        occurrence.startDate(),
        occurrence.endDate(),
        state(occurrence, today),
        occurrence.occurrenceNumber(),
        Long.toString(occurrence.editRevision()));
  }

  private static String state(Occurrence occurrence, LocalDate today) {
    return EventStatus.on(occurrence.startDate(), occurrence.endDate(), today).value();
  }

  private static void checkCurrentPeriod(Occurrence current, Fields proposed, LocalDate today) {
    boolean startChanged = !proposed.startDate().equals(current.startDate());
    boolean endChanged = !proposed.endDate().equals(current.endDate());
    switch (EventStatus.on(current.startDate(), current.endDate(), today)) {
      case UPCOMING -> {
        if (proposed.startDate().isBefore(today)) throw new Rejected(Reason.PAST_DATE);
      }
      case IN_PROGRESS -> {
        if (startChanged) throw new Rejected(Reason.START_LOCKED);
        if (proposed.endDate().isBefore(current.endDate())) {
          throw new Rejected(Reason.END_SHORTENED);
        }
      }
      case ENDED -> {
        if (startChanged || endChanged) throw new Rejected(Reason.PERIOD_ENDED);
      }
    }
  }

  private static void checkRevision(long current, String expected) {
    if (!EDIT_REVISION.matcher(expected).matches()) throw new Rejected(Reason.INVALID_REVISION);
    if (!Long.toString(current).equals(expected)) throw new Rejected(Reason.EDIT_CONFLICT);
  }

  private SeriesNameView saveSeriesName(
      UUID actor, UUID id, EventRepository.EditableSeries current, String name) {
    if (current.name().equals(name)) {
      return new SeriesNameView(id, name, Long.toString(current.editRevision()));
    }
    long revision = repository.updateSeriesName(id, name);
    audit.series(actor, id, current.name(), name);
    return new SeriesNameView(id, name, Long.toString(revision));
  }

  private OccurrenceView saveOccurrence(
      UUID actor, EventRepository.EditableOccurrence row, Fields proposed, LocalDate today) {
    var current = row.occurrence();
    if (proposed.equals(new Fields(current.name(), current.startDate(), current.endDate()))) {
      return view(current, today);
    }
    var saved =
        repository.updateOccurrence(
            current.id(), proposed.name(), proposed.startDate(), proposed.endDate());
    audit.occurrence(actor, row.seriesId(), current, saved);
    return view(saved, today);
  }

  private static String checkedName(String input) {
    String name = NAME_PADDING.matcher(input).replaceAll("");
    if (name.isEmpty() || name.codePointCount(0, name.length()) > 200 || name.indexOf(0) >= 0) {
      throw new Rejected(Reason.INVALID_EVENT);
    }
    return name;
  }

  private static Fields validated(EventInput input) {
    String name = checkedName(input.name());
    var startDate = parseDate(input.startDate());
    var endDate = input.endDate() == null ? startDate : parseDate(input.endDate());
    if (endDate.isBefore(startDate)) throw new Rejected(Reason.INVALID_EVENT);
    return new Fields(name, startDate, endDate);
  }

  private static LocalDate parseDate(String source) {
    if (!DATE.matcher(source).matches() || source.startsWith("0000")) {
      throw new Rejected(Reason.INVALID_EVENT);
    }
    try {
      return LocalDate.parse(source);
    } catch (DateTimeParseException ignored) {
      throw new Rejected(Reason.INVALID_EVENT);
    }
  }

  record EventInput(String name, String startDate, String endDate) {}

  private record Fields(String name, LocalDate startDate, LocalDate endDate) {}

  record SeriesView(UUID id, String name, List<OccurrenceView> occurrences, String editRevision) {}

  record SeriesNameView(UUID id, String name, String editRevision) {}

  record OccurrenceView(
      UUID id,
      String name,
      LocalDate startDate,
      LocalDate endDate,
      String state,
      long occurrenceNumber,
      String editRevision) {}

  enum Reason {
    ACCESS_DENIED,
    INVALID_EVENT,
    SERIES_NOT_FOUND,
    OCCURRENCE_NOT_FOUND,
    INVALID_REVISION,
    EDIT_CONFLICT,
    HIDDEN,
    SERIES_HIDDEN,
    PAST_DATE,
    START_LOCKED,
    END_SHORTENED,
    PERIOD_ENDED
  }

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
