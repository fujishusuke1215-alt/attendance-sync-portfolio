package jp.example.attendance.checkinqr;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.checkinqr.CheckInQrRepository.AuditEntry;
import jp.example.attendance.checkinqr.CheckInQrRepository.Current;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.qr.QrTokens;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckInQrService {
  private final AdministratorAccess administrators;
  private final CheckInQrRepository repository;
  private final QrTokens tokens;

  CheckInQrService(
      AdministratorAccess administrators, CheckInQrRepository repository, QrTokens tokens) {
    this.administrators = administrators;
    this.repository = repository;
    this.tokens = tokens;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<State> status(UUID actor) {
    return administrators.allows(actor)
        ? Optional.of(state(repository.current()))
        : Optional.empty();
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<List<AuditEntry>> recentAudit(UUID actor) {
    return administrators.allows(actor) ? Optional.of(repository.recentAudit()) : Optional.empty();
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Change issue(UUID actor) {
    return change(actor, "issue", "0");
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Change rotate(UUID actor, String expectedRevision) {
    return change(actor, "rotate", expectedRevision);
  }

  private Change change(UUID actor, String action, String expectedRevision) {
    administrators.lockAssignmentsForRead();
    if (!administrators.allows(actor)) {
      repository.audit(actor, action, "denied", null);
      return new Change(Outcome.DENIED, null);
    }

    boolean initial = action.equals("issue");
    Long expected = parseRevision(expectedRevision);
    if (expected == null || (!initial && expected == 0)) {
      return new Change(Outcome.INVALID, null);
    }
    Current current = repository.lockForChange();
    if (current.revision() != expected) {
      repository.audit(actor, action, "conflict", current.revision());
      return new Change(Outcome.CONFLICT, null);
    }
    Current updated = repository.advance(UUID.randomUUID());
    repository.audit(actor, action, "changed", updated.revision());
    return new Change(Outcome.CHANGED, state(updated));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public boolean acceptsForCheckIn(String candidate) {
    // The punch transaction holds this shared lock through its eventual insert or replay.
    Current current = repository.shareForCheckIn();
    return current.revision() > 0
        && QrTokens.matches(tokens.forOffice(current.revision(), current.nonce()), candidate);
  }

  private State state(Current current) {
    if (current.revision() == 0) return new State(null);
    return new State(
        new IssuedQr(
            Long.toString(current.revision()),
            current.issuedAt(),
            tokens.forOffice(current.revision(), current.nonce())));
  }

  private static Long parseRevision(String text) {
    if (text == null || text.length() > 19) return null;
    try {
      long revision = Long.parseLong(text);
      return revision >= 0 && Long.toString(revision).equals(text) ? revision : null;
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  enum Outcome {
    CHANGED,
    DENIED,
    INVALID,
    CONFLICT
  }

  record Change(Outcome outcome, State state) {}

  record State(IssuedQr current) {}

  record IssuedQr(String revision, Instant issuedAt, String token) {}
}
