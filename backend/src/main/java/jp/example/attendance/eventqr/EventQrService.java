package jp.example.attendance.eventqr;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jp.example.attendance.event.EventStatus;
import jp.example.attendance.eventqr.EventQrRepository.AuditEntry;
import jp.example.attendance.eventqr.EventQrRepository.Current;
import jp.example.attendance.eventqr.EventQrRepository.Occurrence;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.qr.QrTokens;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class EventQrService {
  private final AdministratorAccess administrators;
  private final EventQrRepository repository;
  private final QrTokens tokens;
  private final Clock clock;

  EventQrService(
      AdministratorAccess administrators,
      EventQrRepository repository,
      QrTokens tokens,
      Clock clock) {
    this.administrators = administrators;
    this.repository = repository;
    this.tokens = tokens;
    this.clock = clock;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Change status(UUID id, UUID actor) {
    if (!administrators.allows(actor)) return result(Outcome.DENIED);
    return repository
        .occurrence(id)
        .map(
            occurrence ->
                occurrence.unavailable()
                    ? hidden(occurrence)
                    : new Change(
                        Outcome.OK,
                        state(
                            occurrence,
                            repository.current(id).filter(Current::active).orElse(null),
                            statusOf(occurrence))))
        .orElseGet(() -> result(Outcome.MISSING));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public AuditHistory audit(UUID id, UUID actor) {
    if (!administrators.allows(actor)) return new AuditHistory(Outcome.DENIED, List.of());
    if (repository.occurrence(id).isEmpty()) return new AuditHistory(Outcome.MISSING, List.of());
    return new AuditHistory(Outcome.OK, repository.audit(id));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Change issue(UUID id, UUID actor) {
    return change(id, actor, "issue", "0");
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Change rotate(UUID id, UUID actor, String expectedRevision) {
    return change(id, actor, "rotate", expectedRevision);
  }

  private Change change(UUID id, UUID actor, String action, String expectedRevision) {
    administrators.lockAssignmentsForRead();
    if (!administrators.allows(actor)) {
      repository.auditDenialIfKnown(id, actor, action);
      return result(Outcome.DENIED);
    }
    Long expected = parseRevision(expectedRevision);
    if (expected == null || ("rotate".equals(action) && expected == 0)) {
      return result(Outcome.INVALID);
    }
    var occurrence = repository.lockForChange(id);
    if (occurrence.isEmpty()) return result(Outcome.MISSING);
    if (occurrence.get().unavailable()) return hidden(occurrence.get());

    // A revoked QR has no active revision, but future issues continue the counter.
    var previous = repository.current(id);
    long revision = previous.map(Current::revision).orElse(0L);
    long activeRevision = previous.filter(Current::active).map(Current::revision).orElse(0L);
    EventStatus status = statusOf(occurrence.get());
    if (status == EventStatus.ENDED) {
      repository.audit(id, actor, action, "ended", revision);
      return result(Outcome.ENDED);
    }
    if (activeRevision != expected) {
      repository.audit(id, actor, action, "conflict", revision);
      return result(Outcome.CONFLICT);
    }
    Current next = repository.advance(id, revision + 1);
    repository.audit(id, actor, action, "changed", next.revision());
    return new Change(Outcome.OK, state(occurrence.get(), next, status));
  }

  private EventStatus statusOf(Occurrence occurrence) {
    return EventStatus.on(occurrence.startDate(), occurrence.endDate(), EventStatus.today(clock));
  }

  private State state(Occurrence occurrence, Current current, EventStatus status) {
    Issued issued =
        current == null
            ? null
            : new Issued(
                Long.toString(current.revision()),
                current.issuedAt(),
                tokens.forEvent(occurrence.id(), current.revision(), current.nonce()));
    return new State(
        occurrence, status != EventStatus.ENDED, status == EventStatus.IN_PROGRESS, issued);
  }

  private static Change result(Outcome outcome) {
    return new Change(outcome, null);
  }

  private static Change hidden(Occurrence occurrence) {
    return result(occurrence.seriesHidden() ? Outcome.SERIES_HIDDEN : Outcome.HIDDEN);
  }

  private static Long parseRevision(String value) {
    if (value == null || value.length() > 19) return null;
    try {
      long result = Long.parseLong(value);
      return result >= 0 && Long.toString(result).equals(value) ? result : null;
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  enum Outcome {
    OK,
    DENIED,
    MISSING,
    INVALID,
    CONFLICT,
    ENDED,
    HIDDEN,
    SERIES_HIDDEN
  }

  record Change(Outcome outcome, State state) {}

  record AuditHistory(Outcome outcome, List<AuditEntry> entries) {}

  record State(Occurrence occurrence, boolean canModify, boolean canCheckIn, Issued current) {}

  record Issued(String revision, Instant issuedAt, String token) {}
}
