package jp.example.attendance.eventqr;

import java.io.Serial;
import java.util.List;
import java.util.UUID;
import jp.example.attendance.identity.AdministratorAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class EventVisibilityService {
  private final AdministratorAccess administrators;
  private final EventQrRepository qr;
  private final EventVisibilityRepository visibility;

  EventVisibilityService(
      AdministratorAccess administrators,
      EventQrRepository qr,
      EventVisibilityRepository visibility) {
    this.administrators = administrators;
    this.qr = qr;
    this.visibility = visibility;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<EventVisibilityRepository.HiddenOccurrence> hidden(UUID actor) {
    requireAdministrator(actor);
    return visibility.hidden();
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<EventVisibilityRepository.HiddenSeries> hiddenSeries(UUID actor) {
    requireAdministrator(actor);
    return visibility.hiddenSeries();
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public boolean change(UUID actor, UUID id, boolean hide) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    // Use the same occurrence lock as QR rotation to serialize changes and receipts.
    var occurrence = qr.lockForChange(id).orElseThrow(() -> new Rejected(Reason.MISSING));
    if (occurrence.seriesHidden()) throw new Rejected(Reason.SERIES_HIDDEN);
    if (occurrence.hidden() == hide) return false;
    visibility.setHidden(id, hide);
    qr.revoke(id);
    visibility.audit(id, actor, hide ? "hide" : "restore");
    return true;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public boolean changeSeries(UUID actor, UUID id, boolean hide) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    // QR operations and receipts hold a shared lock on this series through their writes.
    boolean hidden =
        visibility.lockSeries(id).orElseThrow(() -> new Rejected(Reason.SERIES_MISSING));
    if (hidden == hide) return false;
    visibility.setSeriesHidden(id, hide);
    if (hide) qr.revokeSeries(id);
    visibility.auditSeries(id, actor, hide ? "hide" : "restore");
    return true;
  }

  private void requireAdministrator(UUID actor) {
    if (!administrators.allows(actor)) throw new Rejected(Reason.DENIED);
  }

  enum Reason {
    DENIED,
    MISSING,
    SERIES_MISSING,
    SERIES_HIDDEN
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
