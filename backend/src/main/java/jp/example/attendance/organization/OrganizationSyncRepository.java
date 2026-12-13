package jp.example.attendance.organization;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class OrganizationSyncRepository {
  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  OrganizationSyncRepository(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  void lockOrganizationSync() {
    template.execute("SELECT pg_advisory_xact_lock(271828, 182845)");
  }

  Map<String, EmployeeState> employeesBySourceCode() {
    return jdbc
        .sql(
            "SELECT id, source_employee_code, display_name, active FROM employees "
                + "WHERE source_employee_code IS NOT NULL")
        .query((row, index) -> employee(row))
        .list()
        .stream()
        .collect(java.util.stream.Collectors.toMap(EmployeeState::sourceCode, value -> value));
  }

  Map<String, DepartmentState> departmentsBySourceCode() {
    return jdbc
        .sql(
            "SELECT id, source_department_code, display_name, parent_id, active "
                + "FROM departments WHERE source_department_code IS NOT NULL")
        .query((row, index) -> department(row))
        .list()
        .stream()
        .collect(java.util.stream.Collectors.toMap(DepartmentState::sourceCode, value -> value));
  }

  boolean hasActiveAdministratorOutside(Collection<UUID> employeeIds) {
    if (employeeIds.isEmpty()) return true;
    return jdbc.sql(
            "SELECT EXISTS (SELECT 1 FROM employee_administrators a "
                + "JOIN employees e ON e.id = a.employee_id AND e.active "
                + "WHERE e.id NOT IN (:employeeIds))")
        .param("employeeIds", employeeIds)
        .query(Boolean.class)
        .single();
  }

  void recordSyncAttempt(UUID actor, String outcome) {
    jdbc.sql(
            "INSERT INTO permission_audit (actor_id, action, outcome) "
                + "VALUES (:actor, 'organization_sync', :outcome)")
        .param("actor", actor)
        .param("outcome", outcome)
        .update();
  }

  void upsertDepartment(
      String id, String sourceCode, String name, String parentId, boolean active) {
    jdbc.sql(
            "INSERT INTO departments "
                + "(id, source_department_code, display_name, parent_id, active) "
                + "VALUES (:id, :sourceCode, :name, :parentId, :active) "
                + "ON CONFLICT (id) DO UPDATE SET "
                + "source_department_code = EXCLUDED.source_department_code, "
                + "display_name = EXCLUDED.display_name, parent_id = EXCLUDED.parent_id, "
                + "active = EXCLUDED.active")
        .param("id", id)
        .param("sourceCode", sourceCode)
        .param("name", name)
        .param("parentId", parentId)
        .param("active", active)
        .update();
  }

  int deactivateMissingDepartments(Collection<String> sourceCodes) {
    if (sourceCodes.isEmpty()) {
      return jdbc.sql(
              "UPDATE departments SET active = false "
                  + "WHERE source_department_code IS NOT NULL AND active")
          .update();
    }
    return jdbc.sql(
            "UPDATE departments SET active = false "
                + "WHERE source_department_code IS NOT NULL AND active "
                + "AND source_department_code NOT IN (:sourceCodes)")
        .param("sourceCodes", sourceCodes)
        .update();
  }

  int deactivateMembershipsInInactiveDepartments() {
    return jdbc.sql(
            "UPDATE employee_department_memberships membership "
                + "SET active = false, deactivated_at = clock_timestamp() "
                + "FROM departments department "
                + "WHERE membership.department_id = department.id "
                + "AND NOT department.active AND membership.active")
        .update();
  }

  void upsertEmployee(
      UUID id,
      String sourceCode,
      String displayName,
      boolean active,
      String positionCode,
      String normalizedEmail) {
    jdbc.sql(
            "INSERT INTO employees "
                + "(id, source_employee_code, display_name, active, source_position_code, "
                + "source_email_normalized) "
                + "VALUES (:id, :sourceCode, :displayName, :active, :positionCode, :email) "
                + "ON CONFLICT (id) DO UPDATE SET "
                + "source_employee_code = EXCLUDED.source_employee_code, "
                + "display_name = EXCLUDED.display_name, active = EXCLUDED.active, "
                + "source_position_code = EXCLUDED.source_position_code, "
                + "source_email_normalized = EXCLUDED.source_email_normalized")
        .param("id", id)
        .param("sourceCode", sourceCode)
        .param("displayName", displayName)
        .param("active", active)
        .param("positionCode", positionCode)
        .param("email", normalizedEmail)
        .update();
  }

  int mergeCheckIns(UUID pendingId, UUID employeeId) {
    if (pendingId.equals(employeeId)) return 0;
    int duplicateDays =
        jdbc.sql(
                "SELECT count(*) FROM attendance_check_ins waiting "
                    + "JOIN attendance_check_ins official USING (attendance_date) "
                    + "WHERE waiting.employee_id = :pending AND official.employee_id = :employee")
            .param("pending", pendingId)
            .param("employee", employeeId)
            .query(Integer.class)
            .single();
    jdbc.sql(
            "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                + "SELECT :employee, attendance_date, checked_at FROM attendance_check_ins "
                + "WHERE employee_id = :pending "
                + "ON CONFLICT (employee_id, attendance_date) DO UPDATE "
                + "SET checked_at = LEAST(attendance_check_ins.checked_at, EXCLUDED.checked_at)")
        .param("pending", pendingId)
        .param("employee", employeeId)
        .update();
    jdbc.sql(
            "UPDATE zac_attendance_sync_state sync_state "
                + "SET state = 'pending', claimed_run_id = NULL, last_attempted_at = NULL, "
                + "last_result_category = 'snapshot_changed', updated_at = clock_timestamp() "
                + "FROM attendance_check_ins check_in "
                + "WHERE check_in.employee_id = sync_state.employee_id "
                + "AND check_in.attendance_date = sync_state.attendance_date "
                + "AND sync_state.employee_id = :employee "
                + "AND sync_state.state IN ('succeeded', 'already_recorded') "
                + "AND sync_state.last_attempted_at IS DISTINCT FROM check_in.checked_at")
        .param("employee", employeeId)
        .update();
    jdbc.sql("DELETE FROM attendance_check_ins WHERE employee_id = :pending")
        .param("pending", pendingId)
        .update();
    return duplicateDays;
  }

  void deactivateEmployee(UUID employeeId) {
    jdbc.sql("UPDATE employees SET active = false, source_position_code = NULL WHERE id = :id")
        .param("id", employeeId)
        .update();
  }

  void auditEmployeeState(UUID actor, UUID target, String action) {
    audit(actor, target, null, action);
  }

  MembershipChanges replaceMemberships(UUID employeeId, Collection<String> departmentIds) {
    List<String> removed =
        departmentIds.isEmpty()
            ? jdbc.sql(
                    "UPDATE employee_department_memberships "
                        + "SET active = false, deactivated_at = clock_timestamp() "
                        + "WHERE employee_id = :employeeId AND active RETURNING department_id")
                .param("employeeId", employeeId)
                .query(String.class)
                .list()
            : jdbc.sql(
                    "UPDATE employee_department_memberships "
                        + "SET active = false, deactivated_at = clock_timestamp() "
                        + "WHERE employee_id = :employeeId AND active "
                        + "AND department_id NOT IN (:departmentIds) RETURNING department_id")
                .param("employeeId", employeeId)
                .param("departmentIds", departmentIds)
                .query(String.class)
                .list();

    var added = new HashSet<String>();
    for (var departmentId : departmentIds) {
      jdbc.sql(
              "INSERT INTO employee_department_memberships "
                  + "(employee_id, department_id, active, deactivated_at) "
                  + "VALUES (:employeeId, :departmentId, true, NULL) "
                  + "ON CONFLICT (employee_id, department_id) DO UPDATE "
                  + "SET active = true, deactivated_at = NULL "
                  + "WHERE NOT employee_department_memberships.active "
                  + "RETURNING department_id")
          .param("employeeId", employeeId)
          .param("departmentId", departmentId)
          .query(String.class)
          .optional()
          .ifPresent(added::add);
    }
    return new MembershipChanges(added.size(), removed.size());
  }

  int deactivateMemberships(UUID employeeId) {
    return jdbc.sql(
            "UPDATE employee_department_memberships "
                + "SET active = false, deactivated_at = clock_timestamp() "
                + "WHERE employee_id = :employeeId AND active")
        .param("employeeId", employeeId)
        .update();
  }

  RevokedRights revokeOperationalRights(Collection<UUID> employeeIds, UUID actor) {
    if (employeeIds.isEmpty()) return new RevokedRights(0, 0, 0);

    var administrators =
        jdbc.sql(
                "DELETE FROM employee_administrators WHERE employee_id IN (:employeeIds) "
                    + "RETURNING employee_id")
            .param("employeeIds", employeeIds)
            .query(UUID.class)
            .list();
    administrators.forEach(id -> audit(actor, id, null, "administrator_revoke"));

    var organizers =
        jdbc.sql(
                "DELETE FROM event_organizers WHERE employee_id IN (:employeeIds) "
                    + "RETURNING employee_id")
            .param("employeeIds", employeeIds)
            .query(UUID.class)
            .list();
    organizers.forEach(id -> audit(actor, id, null, "event_organizer_revoke"));

    var manualScopes =
        jdbc.sql(
                "DELETE FROM department_view_grants WHERE viewer_id IN (:employeeIds) "
                    + "RETURNING viewer_id, department_id")
            .param("employeeIds", employeeIds)
            .query(
                (row, index) ->
                    new PermissionRow(
                        row.getObject("viewer_id", UUID.class), row.getString("department_id")))
            .list();
    manualScopes.forEach(row -> audit(actor, row.employeeId(), row.departmentId(), "view_revoke"));
    return new RevokedRights(administrators.size(), organizers.size(), manualScopes.size());
  }

  ScopeChanges reconcileAutomaticScopes(Collection<String> eligiblePositionCodes, UUID actor) {
    var existing =
        jdbc.sql(
                "SELECT viewer_id, department_id, source_position_code "
                    + "FROM department_sync_view_grants")
            .query(
                (row, index) ->
                    new ScopeRow(
                        row.getObject("viewer_id", UUID.class),
                        row.getString("department_id"),
                        row.getString("source_position_code")))
            .list();
    var existingByKey = new HashMap<ScopeKey, ScopeRow>();
    existing.forEach(row -> existingByKey.put(row.key(), row));

    var desired =
        jdbc.sql(
                "SELECT employee.id AS viewer_id, membership.department_id, "
                    + "employee.source_position_code "
                    + "FROM employees employee "
                    + "JOIN employee_department_memberships membership "
                    + "ON membership.employee_id = employee.id AND membership.active "
                    + "JOIN departments department "
                    + "ON department.id = membership.department_id AND department.active "
                    + "WHERE employee.active AND employee.source_position_code IN (:roleCodes)")
            .param("roleCodes", eligiblePositionCodes)
            .query(
                (row, index) ->
                    new ScopeRow(
                        row.getObject("viewer_id", UUID.class),
                        row.getString("department_id"),
                        row.getString("source_position_code")))
            .list();
    var desiredByKey = new HashMap<ScopeKey, ScopeRow>();
    desired.forEach(row -> desiredByKey.put(row.key(), row));

    int revoked = 0;
    for (var row : existing) {
      if (!desiredByKey.containsKey(row.key())) {
        jdbc.sql(
                "DELETE FROM department_sync_view_grants "
                    + "WHERE viewer_id = :viewer AND department_id = :department")
            .param("viewer", row.viewerId())
            .param("department", row.departmentId())
            .update();
        audit(actor, row.viewerId(), row.departmentId(), "sync_scope_revoke");
        revoked++;
      }
    }

    int granted = 0;
    for (var row : desired) {
      var previous = existingByKey.get(row.key());
      if (previous == null) {
        jdbc.sql(
                "INSERT INTO department_sync_view_grants "
                    + "(viewer_id, department_id, source_position_code) "
                    + "VALUES (:viewer, :department, :positionCode)")
            .param("viewer", row.viewerId())
            .param("department", row.departmentId())
            .param("positionCode", row.positionCode())
            .update();
        audit(actor, row.viewerId(), row.departmentId(), "sync_scope_grant");
        granted++;
      } else if (!previous.positionCode().equals(row.positionCode())) {
        jdbc.sql(
                "UPDATE department_sync_view_grants SET source_position_code = :positionCode, "
                    + "updated_at = clock_timestamp() "
                    + "WHERE viewer_id = :viewer AND department_id = :department")
            .param("positionCode", row.positionCode())
            .param("viewer", row.viewerId())
            .param("department", row.departmentId())
            .update();
      }
    }
    return new ScopeChanges(granted, revoked);
  }

  private void audit(UUID actor, UUID target, String department, String action) {
    jdbc.sql(
            "INSERT INTO permission_audit "
                + "(actor_id, action, outcome, target_employee_id, department_id) "
                + "VALUES (:actor, :action, 'changed', :target, :department)")
        .param("actor", actor)
        .param("action", action)
        .param("target", target)
        .param("department", department)
        .update();
  }

  private static EmployeeState employee(ResultSet row) throws SQLException {
    return new EmployeeState(
        row.getObject("id", UUID.class),
        row.getString("source_employee_code"),
        row.getString("display_name"),
        row.getBoolean("active"));
  }

  private static DepartmentState department(ResultSet row) throws SQLException {
    return new DepartmentState(
        row.getString("id"),
        row.getString("source_department_code"),
        row.getString("display_name"),
        row.getString("parent_id"),
        row.getBoolean("active"));
  }

  record EmployeeState(UUID id, String sourceCode, String displayName, boolean active) {}

  record DepartmentState(
      String id, String sourceCode, String displayName, String parentId, boolean active) {}

  record MembershipChanges(int added, int removed) {}

  record RevokedRights(int administrators, int organizers, int manualScopes) {}

  record ScopeChanges(int granted, int revoked) {}

  private record ScopeKey(UUID viewerId, String departmentId) {}

  private record ScopeRow(UUID viewerId, String departmentId, String positionCode) {
    ScopeKey key() {
      return new ScopeKey(viewerId, departmentId);
    }
  }

  private record PermissionRow(UUID employeeId, String departmentId) {}
}
