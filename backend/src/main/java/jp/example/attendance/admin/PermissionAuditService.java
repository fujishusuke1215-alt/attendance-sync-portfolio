package jp.example.attendance.admin;

import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.admin.PermissionModels.Action;
import jp.example.attendance.admin.PermissionModels.AuditPage;
import jp.example.attendance.admin.PermissionModels.Outcome;
import jp.example.attendance.identity.AdministratorAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PermissionAuditService {
  private static final int AUDIT_PAGE_SIZE = 25;
  private final AdministratorAccess administrators;
  private final PermissionAuditRepository auditLog;

  PermissionAuditService(AdministratorAccess administrators, PermissionAuditRepository auditLog) {
    this.administrators = administrators;
    this.auditLog = auditLog;
  }

  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Optional<AuditPage> audit(UUID actor, String before) {
    if (!administrators.allows(actor)) {
      auditLog.append(actor, Action.AUDIT_READ, Outcome.DENIED, null, null);
      return Optional.empty();
    }
    var entries = auditLog.entriesBefore(parseCursor(before), AUDIT_PAGE_SIZE + 1);
    if (entries.size() <= AUDIT_PAGE_SIZE) return Optional.of(new AuditPage(entries, null));
    var page = entries.subList(0, AUDIT_PAGE_SIZE);
    return Optional.of(new AuditPage(page, page.getLast().id()));
  }

  private static Long parseCursor(String before) {
    if (before == null) return null;
    try {
      long id = Long.parseLong(before);
      if (id > 0 && Long.toString(id).equals(before)) return id;
    } catch (NumberFormatException ignored) {
      // Apply the same response as every other malformed cursor.
    }
    throw new InvalidAuditCursor();
  }

  static final class InvalidAuditCursor extends RuntimeException {
    private static final long serialVersionUID = 1L;
  }
}
