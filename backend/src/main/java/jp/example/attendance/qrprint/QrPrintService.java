package jp.example.attendance.qrprint;

import java.io.Serial;
import java.time.Clock;
import java.util.UUID;
import java.util.regex.Pattern;
import jp.example.attendance.event.EventStatus;
import jp.example.attendance.identity.AdministratorAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
class QrPrintService {
  private static final Pattern REVISION = Pattern.compile("0|[1-9][0-9]{0,18}");
  private final AdministratorAccess administrators;
  private final QrPrintRepository repository;
  private final Clock clock;

  QrPrintService(AdministratorAccess administrators, QrPrintRepository repository, Clock clock) {
    this.administrators = administrators;
    this.repository = repository;
    this.clock = clock;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public State load(UUID actor, UUID occurrence) {
    requireAdministrator(actor);
    requireVisible(occurrence, false);
    return repository
        .find(occurrence)
        .map(saved -> state(saved.design(), saved.revision()))
        .orElseGet(() -> state(QrPrintDesign.DEFAULT, 0));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public State save(UUID actor, UUID occurrence, JsonNode input, JsonNode expectedRevision) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    var visibility = requireVisible(occurrence, true);
    if (visibility != null
        && EventStatus.on(visibility.startDate(), visibility.endDate(), EventStatus.today(clock))
            == EventStatus.ENDED) {
      throw new Rejected(Reason.EVENT_ENDED);
    }
    QrPrintDesign design;
    long expected;
    try {
      design = QrPrintDesign.parse(input);
      if (expectedRevision == null
          || !expectedRevision.isString()
          || !REVISION.matcher(expectedRevision.stringValue()).matches()) {
        throw new IllegalArgumentException();
      }
      expected = Long.parseLong(expectedRevision.stringValue());
    } catch (IllegalArgumentException invalid) {
      throw new Rejected(Reason.INVALID);
    }
    if (design.backgroundId() != null && !repository.lockBackground(design.backgroundId(), false))
      throw new Rejected(Reason.BACKGROUND_MISSING);
    long revision =
        repository
            .save(occurrence, actor, expected, design)
            .orElseThrow(() -> new Rejected(Reason.CONFLICT));
    return state(design, revision);
  }

  private void requireAdministrator(UUID actor) {
    if (!administrators.allows(actor)) throw new Rejected(Reason.DENIED);
  }

  private QrPrintRepository.Visibility requireVisible(UUID occurrence, boolean lock) {
    if (occurrence == null) return null;
    var visibility =
        repository.visibility(occurrence, lock).orElseThrow(() -> new Rejected(Reason.MISSING));
    if (visibility.seriesHidden()) throw new Rejected(Reason.SERIES_HIDDEN);
    if (visibility.hidden()) throw new Rejected(Reason.OCCURRENCE_HIDDEN);
    return visibility;
  }

  private static State state(QrPrintDesign design, long revision) {
    return new State(design, Long.toString(revision), QrPrintDesign.LIMITS);
  }

  record State(QrPrintDesign design, String revision, QrPrintDesign.Limits limits) {}

  enum Reason {
    DENIED,
    MISSING,
    SERIES_HIDDEN,
    OCCURRENCE_HIDDEN,
    EVENT_ENDED,
    INVALID,
    CONFLICT,
    BACKGROUND_MISSING
  }

  static final class Rejected extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;
    final Reason reason;

    Rejected(Reason reason) {
      this.reason = reason;
    }
  }
}
