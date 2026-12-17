package jp.example.attendance.admin;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class PermissionModels {
  private PermissionModels() {}

  enum Permission {
    ADMINISTRATOR,
    EVENT_ORGANIZER,
    DEPARTMENT_VIEW
  }

  enum Action {
    PERMISSIONS_READ,
    AUDIT_READ,
    ADMINISTRATOR_GRANT,
    ADMINISTRATOR_REVOKE,
    EVENT_ORGANIZER_GRANT,
    EVENT_ORGANIZER_REVOKE,
    VIEW_GRANT,
    VIEW_REVOKE;

    String code() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  enum Outcome {
    CHANGED,
    DENIED,
    BLOCKED;

    String code() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  enum Change {
    CHANGED,
    UNCHANGED,
    DENIED,
    BLOCKED,
    INVALID_TARGET,
    TARGET_NOT_FOUND
  }

  record Employee(
      UUID id,
      String displayName,
      boolean administrator,
      boolean eventOrganizer,
      List<String> departmentGrants,
      List<String> organizationDepartmentGrants) {}

  record Department(String id, String displayName, String parentId, boolean active) {}

  record Directory(UUID actorId, List<Employee> employees, List<Department> departments) {}

  record AuditEntry(
      String id,
      Instant occurredAt,
      UUID actorId,
      String actorName,
      UUID targetEmployeeId,
      String targetEmployeeName,
      String departmentId,
      String departmentName,
      String action,
      String outcome) {}

  record AuditPage(List<AuditEntry> entries, String nextBefore) {}
}
