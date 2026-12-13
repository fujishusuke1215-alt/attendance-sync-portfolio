package jp.example.attendance.admin;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import jp.example.attendance.admin.PermissionModels.Action;
import jp.example.attendance.admin.PermissionModels.Change;
import jp.example.attendance.admin.PermissionModels.Directory;
import jp.example.attendance.admin.PermissionModels.Outcome;
import jp.example.attendance.admin.PermissionModels.Permission;
import jp.example.attendance.identity.AdministratorAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PermissionService {
  private static final Pattern DEPARTMENT_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
  private final PermissionRepository repository;

  private final PermissionAuditRepository auditLog;

  private final AdministratorAccess administrators;

  PermissionService(
      PermissionRepository repository,
      PermissionAuditRepository auditLog,
      AdministratorAccess administrators) {
    this.repository = repository;
    this.auditLog = auditLog;
    this.administrators = administrators;
  }

  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Optional<Directory> directory(UUID actor) {
    if (administrators.allows(actor)) return Optional.of(repository.directory(actor));
    auditLog.append(actor, Action.PERMISSIONS_READ, Outcome.DENIED, null, null);
    return Optional.empty();
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Change change(
      UUID actor, String employeeId, Permission permission, String departmentId, boolean grant) {
    // Serialize with every grant or revocation before reading the actor or counting administrators.
    administrators.lockAssignmentsForChange();
    boolean authorized = administrators.allows(actor);
    Action action = actionFor(permission, grant);
    UUID target = parseEmployee(employeeId);
    boolean validDepartment = departmentId == null || DEPARTMENT_ID.matcher(departmentId).matches();
    var active = target == null ? Optional.<Boolean>empty() : repository.employeeActive(target);
    boolean knownDepartment =
        validDepartment && (departmentId == null || repository.isDepartment(departmentId));
    if (!authorized) {
      auditLog.append(
          actor,
          action,
          Outcome.DENIED,
          active.isPresent() ? target : null,
          knownDepartment ? departmentId : null);
      return Change.DENIED;
    }
    if (target == null || !validDepartment) return Change.INVALID_TARGET;
    if (!active.orElse(false) || !knownDepartment) return Change.TARGET_NOT_FOUND;

    if (action == Action.ADMINISTRATOR_REVOKE && !repository.hasOtherAdministrator(target)) {
      auditLog.append(actor, action, Outcome.BLOCKED, target, null);
      return Change.BLOCKED;
    }
    boolean changed =
        switch (permission) {
          case ADMINISTRATOR -> repository.changeAdministrator(target, grant);
          case EVENT_ORGANIZER -> repository.changeEventOrganizer(target, grant);
          case DEPARTMENT_VIEW -> repository.changeViewGrant(target, departmentId, grant);
        };
    if (!changed) return Change.UNCHANGED;
    auditLog.append(actor, action, Outcome.CHANGED, target, departmentId);
    return Change.CHANGED;
  }

  private static Action actionFor(Permission permission, boolean grant) {
    return switch (permission) {
      case ADMINISTRATOR -> grant ? Action.ADMINISTRATOR_GRANT : Action.ADMINISTRATOR_REVOKE;
      case EVENT_ORGANIZER -> grant ? Action.EVENT_ORGANIZER_GRANT : Action.EVENT_ORGANIZER_REVOKE;
      case DEPARTMENT_VIEW -> grant ? Action.VIEW_GRANT : Action.VIEW_REVOKE;
    };
  }

  private static UUID parseEmployee(String text) {
    if (text.length() != 36) return null;
    try {
      UUID id = UUID.fromString(text);
      return id.toString().equalsIgnoreCase(text) ? id : null;
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }
}
