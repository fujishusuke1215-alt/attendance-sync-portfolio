package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import jp.example.attendance.organization.FictionalZacOrganizationSnapshotAdapter;
import jp.example.attendance.organization.FictionalZacOrganizationSnapshotAdapter.DepartmentRow;
import jp.example.attendance.organization.FictionalZacOrganizationSnapshotAdapter.EmployeeRow;
import jp.example.attendance.organization.FictionalZacOrganizationSnapshotAdapter.Response;
import jp.example.attendance.organization.OrganizationSnapshot;
import jp.example.attendance.organization.OrganizationSnapshot.Department;
import jp.example.attendance.organization.OrganizationSnapshot.Employee;
import jp.example.attendance.organization.OrganizationSyncService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class OrganizationSyncApiIT extends PostgresApiTestSupport {
  private static final String SYNC = "/api/v1/admin/organization-sync";
  private static final String DEPARTMENT_GRANTS =
      "/api/v1/admin/employees/00000000-0000-4000-8000-000000000004/view-grants/";
  private static final UUID ADMIN_UUID = UUID.fromString(ADMIN_ID);
  private static final UUID SCOPED_ADMIN_UUID = UUID.fromString(SCOPED_ADMIN_ID);

  @Autowired OrganizationSyncService synchronizer;
  @Autowired FictionalZacOrganizationSnapshotAdapter adapter;

  @Test
  void onlyAnActiveAdministratorCanRunTheFictionalSnapshotAndTheOperationIsRepeatable()
      throws Exception {
    assertUnauthorized(send(SYNC, null, "{}", "POST"));
    assertProblem(send(SYNC, MANAGER, "{}", "POST"), 403, "access_denied");

    var first = send(SYNC, ADMIN, "{}", "POST");
    assertThat(first.statusCode()).isEqualTo(200);
    assertThat(body(first).path("outcome").stringValue()).isEqualTo("completed");
    assertThat(body(first).path("employeesProcessed").intValue()).isEqualTo(14);
    assertThat(body(first).path("departmentsProcessed").intValue()).isEqualTo(12);
    assertThat(body(first).path("automaticScopesGranted").intValue()).isZero();
    assertThat(first.body()).doesNotContain("DEMO-001", "sourceEmployeeCode", ADMIN);

    var second = body(send(SYNC, ADMIN, "{}", "POST"));
    assertThat(second.path("outcome").stringValue()).isEqualTo("completed");
    assertThat(second.path("automaticScopesGranted").intValue()).isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM employees WHERE source_employee_code = 'DEMO-010'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM department_sync_view_grants").query(Long.class).single())
        .isEqualTo(3);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM permission_audit WHERE action = 'organization_sync' AND"
                        + " outcome = 'denied'")
                .query(Long.class)
                .single())
        .isEqualTo(1);

    var directory = body(send(PERMISSIONS, ADMIN, null));
    var manager = employee(directory, "00000000-0000-4000-8000-000000000004");
    assertThat(manager.path("organizationDepartmentGrants").toString())
        .contains(departmentIdByName("法人営業部"));
    assertThat(manager.path("departmentGrants").toString()).doesNotContain("service");
    assertProfile(MANAGER, false, true);
  }

  @Test
  void roleAndAffiliationChangesReconcileOnlyAutomaticScopesAndShareDescendantVisibility()
      throws Exception {
    synchronizer.synchronize(ADMIN_UUID, snapshot());
    jdbc.sql("DELETE FROM department_view_grants WHERE viewer_id = CAST(:viewer AS uuid)")
        .param("viewer", "00000000-0000-4000-8000-000000000004")
        .update();

    synchronizer.synchronize(
        ADMIN_UUID,
        snapshot(
            employee("DEMO-004", "法人営業部長", true, "STAFF", List.of("FICTIONAL-SALES-HQ")),
            employee(
                "DEMO-001", "社員A", true, "DEPARTMENT_HEAD", List.of("FICTIONAL-CORPORATE-SALES"))));

    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM department_sync_view_grants "
                        + "WHERE viewer_id = CAST(:viewer AS uuid)")
                .param("viewer", "00000000-0000-4000-8000-000000000004")
                .query(Long.class)
                .single())
        .isZero();
    assertProfile(EMPLOYEE_A, false, true);
    var descendants = body(send("/api/v1/team-attendance", EMPLOYEE_A, null));
    assertThat(descendants.path("members").toString()).contains("社員C", "社員D");
    assertThat(descendants.path("members").toString()).doesNotContain("社員B");

    var grants =
        jdbc.sql(
                "SELECT department_id FROM department_sync_view_grants "
                    + "WHERE viewer_id = CAST(:viewer AS uuid)")
            .param("viewer", A_ID)
            .query(String.class)
            .list();
    assertThat(grants).containsExactly("operations");

    jdbc.sql(
            "INSERT INTO department_view_grants (viewer_id, department_id) "
                + "VALUES (CAST(:viewer AS uuid), 'operations')")
        .param("viewer", "00000000-0000-4000-8000-000000000004")
        .update();
    synchronizer.synchronize(
        ADMIN_UUID,
        snapshot(
            employee("DEMO-004", "法人営業部長", true, "STAFF", List.of("FICTIONAL-SALES-HQ")),
            employee("DEMO-001", "社員A", true, "STAFF", List.of("FICTIONAL-SALES-HQ"))));
    assertThat(
            jdbc.sql(
                    "SELECT department_id FROM department_view_grants "
                        + "WHERE viewer_id = CAST(:viewer AS uuid)")
                .param("viewer", "00000000-0000-4000-8000-000000000004")
                .query(String.class)
                .list())
        .containsExactly("operations");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM department_sync_view_grants "
                        + "WHERE viewer_id = CAST(:viewer AS uuid)")
                .param("viewer", "00000000-0000-4000-8000-000000000004")
                .query(Long.class)
                .single())
        .isZero();
    var managerMembers = body(send("/api/v1/team-attendance", MANAGER, null));
    assertThat(managerMembers.path("members").toString()).contains("社員C");
    assertThat(managerMembers.path("members").toString()).doesNotContain("社員A");
  }

  @Test
  void automaticScopesAreSharedByAttendanceAndAccessLogButAdministratorRightsDoNotGrantScope()
      throws Exception {
    synchronizer.synchronize(
        ADMIN_UUID,
        snapshot(
            employee(
                "DEMO-001", "社員A", true, "DIVISION_HEAD", List.of("FICTIONAL-CORPORATE-SALES"))));
    assertProfile(EMPLOYEE_A, false, true);

    jdbc.sql(
            "INSERT INTO access_log_imports (id, period_start, period_end, uploaded_by_employee_id,"
                + " status, source_row_count, imported_entry_count, unresolved_card_count,"
                + " parse_error_count) VALUES ('00000000-0000-4000-8000-000000009900', DATE"
                + " '2026-01-01', DATE '2026-01-10', CAST(:actor AS uuid), 'active', 2, 2, 0, 0)")
        .param("actor", ADMIN_ID)
        .update();
    jdbc.sql(
            "INSERT INTO access_log_entries (import_id, employee_id, entry_date, first_entry_at) "
                + "VALUES ('00000000-0000-4000-8000-000000009900', CAST(:inside AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:00:00+09'), "
                + "('00000000-0000-4000-8000-000000009900', CAST(:outside AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:10:00+09')")
        .param("inside", "00000000-0000-4000-8000-000000000008")
        .param("outside", B_ID)
        .update();
    var reconciliation =
        body(
            send(
                "/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05",
                EMPLOYEE_A,
                null));
    assertThat(reconciliation.path("rows").toString()).contains("社員C");
    assertThat(reconciliation.path("rows").toString()).doesNotContain("社員B");
    assertProblem(
        send("/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05", ADMIN, null),
        403,
        "access_scope_required");
    assertProblem(send("/api/v1/team-attendance", ADMIN, null), 403, "access_denied");
    assertThat(
            send(
                    "/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05",
                    SCOPED_ADMIN,
                    null)
                .statusCode())
        .isEqualTo(200);
  }

  @Test
  void fictionalSalesDepartmentHeadAndEastSectionHeadSeeOnlyTheirCurrentScopeInBothScreens()
      throws Exception {
    clock.set("2026-01-05T00:00:00Z");
    synchronizer.synchronize(ADMIN_UUID, snapshot());
    jdbc.sql(
            "INSERT INTO access_log_imports (id, period_start, period_end, uploaded_by_employee_id,"
                + " status, source_row_count, imported_entry_count, unresolved_card_count,"
                + " parse_error_count) VALUES ('00000000-0000-4000-8000-000000009903', DATE"
                + " '2026-01-01', DATE '2026-01-10', CAST(:actor AS uuid), 'active', 3, 3, 0, 0)")
        .param("actor", ADMIN_ID)
        .update();
    jdbc.sql(
            "INSERT INTO access_log_entries (import_id, employee_id, entry_date, first_entry_at) "
                + "VALUES ('00000000-0000-4000-8000-000000009903', CAST(:east AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:00:00+09'), "
                + "('00000000-0000-4000-8000-000000009903', CAST(:west AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:05:00+09'), "
                + "('00000000-0000-4000-8000-000000009903', CAST(:tech AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:10:00+09')")
        .param("east", A_ID)
        .param("west", "00000000-0000-4000-8000-000000000008")
        .param("tech", B_ID)
        .update();

    assertThat(automaticScopeNames("00000000-0000-4000-8000-000000000004"))
        .containsExactly("法人営業部");
    var departmentAttendance = body(send("/api/v1/team-attendance?date=2026-01-05", MANAGER, null));
    assertThat(departmentAttendance.path("members").toString())
        .contains("社員A", "社員C")
        .doesNotContain("社員B");
    var departmentAccess =
        body(
            send("/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05", MANAGER, null));
    assertThat(departmentAccess.path("rows").toString())
        .contains("社員A", "社員C")
        .doesNotContain("社員B");

    synchronizer.synchronize(
        ADMIN_UUID,
        snapshot(
            employee(
                "DEMO-004", "東日本営業課長", true, "SECTION_HEAD", List.of("FICTIONAL-SALES-EAST"))));
    assertThat(automaticScopeNames("00000000-0000-4000-8000-000000000004"))
        .containsExactly("東日本営業課");
    var sectionAttendance = body(send("/api/v1/team-attendance?date=2026-01-05", MANAGER, null));
    assertThat(sectionAttendance.path("members").toString())
        .contains("社員A")
        .doesNotContain("社員C", "社員B");
    var sectionAccess =
        body(
            send("/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05", MANAGER, null));
    assertThat(sectionAccess.path("rows").toString()).contains("社員A").doesNotContain("社員C", "社員B");
  }

  @Test
  void unknownAffiliationsPreserveMembershipsWhileExplicitNoAffiliationClearsThem() {
    synchronizer.synchronize(ADMIN_UUID, snapshot());
    var unknown = new Employee("DEMO-002", "社員B", true, true, null, null);
    synchronizer.synchronize(ADMIN_UUID, snapshot(unknown));
    assertThat(membershipCount(B_ID)).isEqualTo(1);

    synchronizer.synchronize(
        ADMIN_UUID, snapshot(employee("DEMO-002", "社員B", true, null, List.of())));
    assertThat(membershipCount(B_ID)).isZero();
  }

  @Test
  void fictionalInputAdapterPreservesUnknownDataAndRejectsIncompleteSnapshotsBeforeSync() {
    synchronizer.synchronize(ADMIN_UUID, snapshot());
    assertThat(membershipCount(B_ID)).isEqualTo(1);

    var source = responseFrom(snapshot());
    var unknownAffiliation =
        withEmployee(
            source,
            "DEMO-002",
            row ->
                new EmployeeRow(
                    row.code(),
                    row.displayName(),
                    row.validity(),
                    row.retirementDateFieldPresent(),
                    row.retirementDate(),
                    row.positionCodeFieldPresent(),
                    row.positionCode(),
                    List.of("UNKNOWN-DEPARTMENT")));
    var unknownSnapshot = adapter.adapt(unknownAffiliation);
    assertThat(unknownSnapshot.complete()).isTrue();
    assertThat(
            unknownSnapshot.employees().stream()
                .filter(employee -> employee.code().equals("DEMO-002"))
                .findFirst()
                .orElseThrow()
                .departmentCodes())
        .isNull();
    synchronizer.synchronize(ADMIN_UUID, unknownSnapshot);
    assertThat(membershipCount(B_ID)).isEqualTo(1);

    var incomplete =
        withEmployee(
            source,
            "DEMO-002",
            row ->
                new EmployeeRow(
                    row.code(),
                    row.displayName(),
                    false,
                    row.retirementDateFieldPresent(),
                    row.retirementDate(),
                    row.positionCodeFieldPresent(),
                    row.positionCode(),
                    List.of()));
    var rejected =
        adapter.adapt(new Response(false, incomplete.departments(), incomplete.employees()));
    assertThat(rejected.complete()).isFalse();
    assertThatThrownBy(() -> synchronizer.synchronize(ADMIN_UUID, rejected))
        .isInstanceOf(RuntimeException.class);
    assertThat(employeeIsActive(B_ID)).isTrue();
    assertThat(membershipCount(B_ID)).isEqualTo(1);

    var missingRole =
        withEmployee(
            source,
            "DEMO-004",
            row ->
                new EmployeeRow(
                    row.code(),
                    row.displayName(),
                    row.validity(),
                    row.retirementDateFieldPresent(),
                    row.retirementDate(),
                    false,
                    null,
                    row.affiliationCodes()));
    var missingRoleSnapshot = adapter.adapt(missingRole);
    assertThatThrownBy(() -> synchronizer.synchronize(ADMIN_UUID, missingRoleSnapshot))
        .isInstanceOf(RuntimeException.class);
    assertThat(automaticScopeCount("00000000-0000-4000-8000-000000000004")).isEqualTo(1);

    var noAffiliation =
        withEmployee(
            source,
            "DEMO-002",
            row ->
                new EmployeeRow(
                    row.code(),
                    row.displayName(),
                    row.validity(),
                    row.retirementDateFieldPresent(),
                    row.retirementDate(),
                    row.positionCodeFieldPresent(),
                    row.positionCode(),
                    List.of()));
    synchronizer.synchronize(ADMIN_UUID, adapter.adapt(noAffiliation));
    assertThat(membershipCount(B_ID)).isZero();

    var multipleAffiliations =
        withEmployee(
            source,
            "DEMO-001",
            row ->
                new EmployeeRow(
                    row.code(),
                    row.displayName(),
                    row.validity(),
                    row.retirementDateFieldPresent(),
                    row.retirementDate(),
                    row.positionCodeFieldPresent(),
                    row.positionCode(),
                    List.of("FICTIONAL-SALES-HQ", "FICTIONAL-CORPORATE-SALES")));
    synchronizer.synchronize(ADMIN_UUID, adapter.adapt(multipleAffiliations));
    assertThat(membershipCount(A_ID)).isEqualTo(2);
  }

  @Test
  void rootAffiliationUsesAnUnassignedScopeAndTracksMovesWithoutDuplicates() throws Exception {
    clock.set("2026-01-05T00:00:00Z");
    String managerId = "00000000-0000-4000-8000-000000000004";
    jdbc.sql("DELETE FROM department_view_grants WHERE viewer_id = CAST(:manager AS uuid)")
        .param("manager", managerId)
        .update();
    jdbc.sql(
            "INSERT INTO department_view_grants (viewer_id, department_id) "
                + "VALUES (CAST(:manager AS uuid), 'general')")
        .param("manager", managerId)
        .update();

    var response =
        withEmployee(
            responseFrom(snapshot()),
            "DEMO-009",
            row ->
                withAffiliations(row, List.of("FICTIONAL-SALES-HQ", "FICTIONAL-CORPORATE-SALES")));
    var employees = new ArrayList<>(response.employees());
    employees.add(
        new EmployeeRow(
            "DEMO-011", "ルート所属社員", true, true, null, true, null, List.of("FICTIONAL-COMPANY")));
    response = new Response(true, response.departments(), employees);

    var concreteResponse =
        withEmployee(
            response,
            "DEMO-004",
            row -> withAffiliations(row, List.of("FICTIONAL-CORPORATE-SALES")));
    var concreteSnapshot = adapter.adapt(concreteResponse);
    synchronizer.synchronize(ADMIN_UUID, concreteSnapshot);

    String rootEmployeeId = employeeIdBySourceCode("DEMO-011");
    String planningEmployeeId = employeeIdBySourceCode("DEMO-001");
    String supportEmployeeId = employeeIdBySourceCode("DEMO-008");
    assertThat(automaticScopeNames(managerId)).containsExactly("法人営業部");
    assertThat(membershipCount(rootEmployeeId)).isEqualTo(1);
    assertThat(sourceDepartmentCount()).isEqualTo(12);

    synchronizer.synchronize(ADMIN_UUID, adapter.adapt(concreteResponse));
    assertThat(sourceDepartmentCount()).isEqualTo(12);
    assertThat(countSourceEmployee("DEMO-011")).isEqualTo(1);
    assertThat(membershipCount(rootEmployeeId)).isEqualTo(1);
    assertThat(automaticScopeNames(managerId)).containsExactly("法人営業部");

    jdbc.sql(
            "INSERT INTO access_log_imports (id, period_start, period_end, uploaded_by_employee_id,"
                + " status, source_row_count, imported_entry_count, unresolved_card_count,"
                + " parse_error_count) VALUES ('00000000-0000-4000-8000-000000009902', DATE"
                + " '2026-01-01', DATE '2026-01-10', CAST(:actor AS uuid), 'active', 3, 3, 0, 0)")
        .param("actor", ADMIN_ID)
        .update();
    jdbc.sql(
            "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                + "VALUES (CAST(:planning AS uuid), DATE '2026-01-05', "
                + "TIMESTAMPTZ '2026-01-05 08:50:00+09'), "
                + "(CAST(:support AS uuid), DATE '2026-01-05', "
                + "TIMESTAMPTZ '2026-01-05 08:30:00+09'), "
                + "(CAST(:root AS uuid), DATE '2026-01-05', "
                + "TIMESTAMPTZ '2026-01-05 08:55:00+09')")
        .param("planning", planningEmployeeId)
        .param("support", supportEmployeeId)
        .param("root", rootEmployeeId)
        .update();
    jdbc.sql(
            "INSERT INTO access_log_entries (import_id, employee_id, entry_date, first_entry_at) "
                + "VALUES ('00000000-0000-4000-8000-000000009902', CAST(:planning AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:00:00+09'), "
                + "('00000000-0000-4000-8000-000000009902', CAST(:support AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:00:00+09'), "
                + "('00000000-0000-4000-8000-000000009902', CAST(:root AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:00:00+09')")
        .param("planning", planningEmployeeId)
        .param("support", supportEmployeeId)
        .param("root", rootEmployeeId)
        .update();

    var concreteAttendance = body(send("/api/v1/team-attendance?date=2026-01-05", MANAGER, null));
    assertThat(concreteAttendance.path("members").toString())
        .contains("社員A", "社員C", "社員D")
        .doesNotContain("ルート所属社員");
    var concreteReconciliation =
        body(
            send("/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05", MANAGER, null));
    assertThat(concreteReconciliation.path("rows").toString())
        .contains("社員A", "社員C")
        .doesNotContain("ルート所属社員");

    var rootResponse =
        withEmployee(
            response, "DEMO-004", row -> withAffiliations(row, List.of("FICTIONAL-COMPANY")));
    var rootSnapshot = adapter.adapt(rootResponse);
    synchronizer.synchronize(ADMIN_UUID, rootSnapshot);

    assertThat(automaticScopeNames(managerId)).containsExactly("全社 / 未割当");
    assertThat(manualScopeCount(managerId)).isEqualTo(1);
    assertThat(membershipCount(rootEmployeeId)).isEqualTo(1);
    assertThat(departmentIdByName("全社 / 未割当"))
        .isEqualTo(
            jdbc.sql(
                    "SELECT department.id FROM employee_department_memberships membership "
                        + "JOIN departments department ON department.id = membership.department_id "
                        + "WHERE membership.employee_id = CAST(:employee AS uuid) AND membership.active")
                .param("employee", rootEmployeeId)
                .query(String.class)
                .single());

    synchronizer.synchronize(ADMIN_UUID, adapter.adapt(rootResponse));
    assertThat(sourceDepartmentCount()).isEqualTo(12);
    assertThat(unassignedDepartmentCount()).isEqualTo(1);
    assertThat(countSourceEmployee("DEMO-011")).isEqualTo(1);
    assertThat(membershipCount(rootEmployeeId)).isEqualTo(1);
    assertThat(automaticScopeNames(managerId)).containsExactly("全社 / 未割当");
    assertThat(manualScopeCount(managerId)).isEqualTo(1);

    var rootAttendance = body(send("/api/v1/team-attendance?date=2026-01-05", MANAGER, null));
    assertThat(rootAttendance.path("members").toString())
        .contains("ルート所属社員", "社員B")
        .doesNotContain("社員A", "社員C", "社員D");
    var rootReconciliation =
        body(
            send("/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05", MANAGER, null));
    assertThat(rootReconciliation.path("rows").toString())
        .contains("ルート所属社員")
        .doesNotContain("社員A", "社員C", "社員D");

    synchronizer.synchronize(ADMIN_UUID, adapter.adapt(concreteResponse));
    assertThat(automaticScopeNames(managerId)).containsExactly("法人営業部");
    assertThat(manualScopeCount(managerId)).isEqualTo(1);
    var movedBackAttendance = body(send("/api/v1/team-attendance?date=2026-01-05", MANAGER, null));
    assertThat(movedBackAttendance.path("members").toString())
        .contains("社員A", "社員B", "社員C", "社員D")
        .doesNotContain("ルート所属社員");
    var movedBackReconciliation =
        body(
            send("/api/v1/access-log-reconciliation?from=2026-01-05&to=2026-01-05", MANAGER, null));
    assertThat(movedBackReconciliation.path("rows").toString())
        .contains("社員A", "社員C")
        .doesNotContain("ルート所属社員");
  }

  @Test
  void deactivationRevokesRightsButKeepsHistoryAndRehireUsesTheSameSourceIdentity()
      throws Exception {
    synchronizer.synchronize(
        ADMIN_UUID,
        snapshot(
            employee("DEMO-001", "社員A", true, "DEPARTMENT_HEAD", List.of("FICTIONAL-COMPANY"))));
    assertChanged(PERMISSION_TARGET + A_ID + "/administrator", ADMIN, "PUT", true);
    assertChanged(PERMISSION_TARGET + A_ID + "/event-organizer", ADMIN, "PUT", true);
    assertChanged(PERMISSION_TARGET + A_ID + "/view-grants/general", ADMIN, "PUT", true);

    var created =
        body(
            send(
                "/api/v1/admin/events",
                ADMIN,
                "{\"name\":\"同期後も残る架空イベント\",\"startDate\":\"1970-01-01\"}",
                "POST"));
    String occurrence = created.path("occurrences").get(0).path("id").stringValue();
    jdbc.sql(
            "INSERT INTO event_attendances (occurrence_id, employee_id, attendance_date,"
                + " recorded_at) VALUES (CAST(:occurrence AS uuid), CAST(:employee AS uuid), DATE"
                + " '1970-01-01', TIMESTAMPTZ '1970-01-01 09:30:00+09')")
        .param("occurrence", occurrence)
        .param("employee", A_ID)
        .update();
    jdbc.sql(
            "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                + "VALUES (CAST(:employee AS uuid), DATE '2026-01-05', "
                + "TIMESTAMPTZ '2026-01-05 08:55:00+09')")
        .param("employee", A_ID)
        .update();
    jdbc.sql(
            "INSERT INTO access_log_imports (id, period_start, period_end, uploaded_by_employee_id,"
                + " status, source_row_count, imported_entry_count, unresolved_card_count,"
                + " parse_error_count) VALUES ('00000000-0000-4000-8000-000000009901', DATE"
                + " '2026-01-01', DATE '2026-01-10', CAST(:actor AS uuid), 'active', 1, 1, 0, 0)")
        .param("actor", ADMIN_ID)
        .update();
    jdbc.sql(
            "INSERT INTO access_log_entries (import_id, employee_id, entry_date, first_entry_at) "
                + "VALUES ('00000000-0000-4000-8000-000000009901', CAST(:employee AS uuid), "
                + "DATE '2026-01-05', TIMESTAMPTZ '2026-01-05 09:00:00+09')")
        .param("employee", A_ID)
        .update();

    synchronizer.synchronize(
        ADMIN_UUID, snapshot(employee("DEMO-001", "社員A", false, null, List.of())));
    assertThat(
            jdbc.sql("SELECT active FROM employees WHERE id = CAST(:id AS uuid)")
                .param("id", A_ID)
                .query(Boolean.class)
                .single())
        .isFalse();
    assertThat(count("employee_administrators", "employee_id", A_ID)).isZero();
    assertThat(count("event_organizers", "employee_id", A_ID)).isZero();
    assertThat(count("department_view_grants", "viewer_id", A_ID)).isZero();
    assertThat(count("department_sync_view_grants", "viewer_id", A_ID)).isZero();
    assertThat(count("attendance_check_ins", "employee_id", A_ID)).isEqualTo(1);
    assertThat(count("event_attendances", "employee_id", A_ID)).isEqualTo(1);
    assertThat(count("access_log_entries", "employee_id", A_ID)).isEqualTo(1);

    synchronizer.synchronize(
        ADMIN_UUID,
        snapshot(employee("DEMO-001", "社員A再雇用", true, null, List.of("FICTIONAL-SALES-HQ"))));
    assertThat(
            jdbc.sql("SELECT id FROM employees WHERE source_employee_code = 'DEMO-001'")
                .query(UUID.class)
                .single())
        .isEqualTo(UUID.fromString(A_ID));
    assertThat(count("employee_administrators", "employee_id", A_ID)).isZero();
    assertThat(count("event_organizers", "employee_id", A_ID)).isZero();
    assertThat(count("department_view_grants", "viewer_id", A_ID)).isZero();
    assertThat(count("department_sync_view_grants", "viewer_id", A_ID)).isZero();

    synchronizer.synchronize(
        ADMIN_UUID,
        snapshot(
            employee("DEMO-001", "社員A再雇用", true, "DIVISION_HEAD", List.of("FICTIONAL-COMPANY"))));
    assertThat(count("department_sync_view_grants", "viewer_id", A_ID)).isEqualTo(1);
    assertThat(count("attendance_check_ins", "employee_id", A_ID)).isEqualTo(1);
    assertThat(count("event_attendances", "employee_id", A_ID)).isEqualTo(1);
    assertThat(count("access_log_entries", "employee_id", A_ID)).isEqualTo(1);
  }

  @Test
  void refusesAFullSnapshotThatWouldRemoveEveryActiveAdministrator() {
    var result =
        synchronizer.synchronize(
            ADMIN_UUID,
            snapshot(
                employee("DEMO-005", "管理者", false, null, List.of()),
                employee("DEMO-006", "閲覧範囲付き管理者", false, null, List.of())));
    assertThat(result.outcome()).isEqualTo("last_administrator");
    assertThat(jdbc.sql("SELECT count(*) FROM employee_administrators").query(Long.class).single())
        .isEqualTo(2);
    assertThat(
            jdbc.sql("SELECT count(*) FROM employees WHERE NOT active").query(Long.class).single())
        .isZero();
    assertThat(
            jdbc.sql(
                    "SELECT outcome FROM permission_audit WHERE action = 'organization_sync' ORDER"
                        + " BY id DESC LIMIT 1")
                .query(String.class)
                .single())
        .isEqualTo("blocked");
  }

  @Test
  void serializesSnapshotDeactivationWithAnAdministratorRevocation() throws Exception {
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.createStatement()) {
        statement.execute("LOCK TABLE employee_administrators IN SHARE ROW EXCLUSIVE MODE");
      }
      var changedSnapshot = snapshot(employee("DEMO-005", "管理者", false, null, List.of()));
      var sync = pool.submit(() -> synchronizer.synchronize(SCOPED_ADMIN_UUID, changedSnapshot));
      var revoke =
          pool.<HttpResponse<String>>submit(
              () -> send(PERMISSION_TARGET + ADMIN_ID + "/administrator", ADMIN, null, "DELETE"));
      try {
        awaitWaitingStatements(observer, "LOCK TABLE employee_administrators%", 2);
      } finally {
        blocker.commit();
      }
      assertThat(sync.get(10, TimeUnit.SECONDS).outcome()).isEqualTo("completed");
      HttpResponse<String> permission = revoke.get(10, TimeUnit.SECONDS);
      assertThat(permission.statusCode()).isIn(200, 403);
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM employee_administrators a JOIN employees e "
                          + "ON e.id = a.employee_id AND e.active")
                  .query(Long.class)
                  .single())
          .isEqualTo(1);
      assertThat(
              jdbc.sql("SELECT active FROM employees WHERE id = CAST(:id AS uuid)")
                  .param("id", ADMIN_ID)
                  .query(Boolean.class)
                  .single())
          .isFalse();
    }
  }

  @Test
  void rollsBackEarlierDepartmentAndEmployeeWritesWhenALaterDatabaseWriteFails() throws Exception {
    try (var connection = openDirectConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "CREATE FUNCTION fail_demo_employee_sync() RETURNS trigger LANGUAGE plpgsql AS $$ "
              + "BEGIN IF NEW.source_employee_code = 'DEMO-002' THEN "
              + "RAISE EXCEPTION 'disposable sync rollback probe'; END IF; RETURN NEW; END $$");
      statement.execute(
          "CREATE TRIGGER fail_demo_employee_sync BEFORE UPDATE ON employees "
              + "FOR EACH ROW EXECUTE FUNCTION fail_demo_employee_sync()");
      try {
        var normal =
            snapshot(employee("DEMO-001", "一時的な変更", true, null, List.of("FICTIONAL-SALES-HQ")));
        var changedDepartments =
            normal.departments().stream()
                .map(
                    department ->
                        department.code().equals("FICTIONAL-COMPANY")
                            ? new Department(department.code(), "ロールバック対象の名称", null, true)
                            : department)
                .toList();
        var failed = new OrganizationSnapshot(true, changedDepartments, normal.employees());
        assertThatThrownBy(() -> synchronizer.synchronize(ADMIN_UUID, failed))
            .isInstanceOf(RuntimeException.class);
      } finally {
        statement.execute("DROP TRIGGER fail_demo_employee_sync ON employees");
        statement.execute("DROP FUNCTION fail_demo_employee_sync()");
      }
    }
    assertThat(
            jdbc.sql("SELECT display_name FROM departments WHERE id = 'service'")
                .query(String.class)
                .single())
        .isEqualTo("全社");
    assertThat(
            jdbc.sql("SELECT display_name FROM employees WHERE id = CAST(:id AS uuid)")
                .param("id", A_ID)
                .query(String.class)
                .single())
        .isEqualTo("社員A");
    assertThat(
            jdbc.sql("SELECT count(*) FROM permission_audit WHERE action = 'organization_sync'")
                .query(Long.class)
                .single())
        .isZero();
    assertThat(synchronizer.synchronize(ADMIN_UUID, snapshot()).outcome()).isEqualTo("completed");
  }

  @Test
  void countsMembershipsRemovedByRetiringADepartmentOnlyOnce() {
    synchronizer.synchronize(ADMIN_UUID, snapshot());
    var reassigned = snapshot(employee("DEMO-008", "社員C", true, "STAFF", List.of()));
    var closed =
        new OrganizationSnapshot(
            true,
            reassigned.departments().stream()
                .filter(d -> !d.code().equals("FICTIONAL-SALES-WEST"))
                .toList(),
            reassigned.employees());
    assertThat(synchronizer.synchronize(ADMIN_UUID, closed).affiliationsRemoved()).isEqualTo(1);
    assertThat(synchronizer.synchronize(ADMIN_UUID, closed).affiliationsRemoved()).isZero();
  }

  private static OrganizationSnapshot snapshot(Employee... changes) {
    var departments =
        List.of(
            new Department("FICTIONAL-COMPANY", "全社", null, true),
            new Department("FICTIONAL-SALES-HQ", "営業本部", "FICTIONAL-COMPANY", true),
            new Department("FICTIONAL-TECH-HQ", "技術本部", "FICTIONAL-COMPANY", true),
            new Department("FICTIONAL-CORPORATE-SALES", "法人営業部", "FICTIONAL-SALES-HQ", true),
            new Department("FICTIONAL-SALES-PLANNING", "営業企画部", "FICTIONAL-SALES-HQ", true),
            new Department("FICTIONAL-SALES-EAST", "東日本営業課", "FICTIONAL-CORPORATE-SALES", true),
            new Department("FICTIONAL-SALES-WEST", "西日本営業課", "FICTIONAL-CORPORATE-SALES", true),
            new Department("FICTIONAL-DEVELOPMENT", "開発部", "FICTIONAL-TECH-HQ", true),
            new Department("FICTIONAL-QUALITY", "品質保証部", "FICTIONAL-TECH-HQ", true),
            new Department("FICTIONAL-APP-DEVELOPMENT", "アプリ開発課", "FICTIONAL-DEVELOPMENT", true),
            new Department(
                "FICTIONAL-PLATFORM-DEVELOPMENT", "基盤開発課", "FICTIONAL-DEVELOPMENT", true));
    var employees =
        new ArrayList<>(
            List.of(
                employee("DEMO-001", "社員A", true, "STAFF", List.of("FICTIONAL-SALES-EAST")),
                employee(
                    "DEMO-002", "社員B", true, "STAFF", List.of("FICTIONAL-PLATFORM-DEVELOPMENT")),
                employee("DEMO-003", "閲覧テスト利用者", true, null, List.of()),
                employee(
                    "DEMO-004",
                    "法人営業部長",
                    true,
                    "DEPARTMENT_HEAD",
                    List.of("FICTIONAL-CORPORATE-SALES")),
                employee("DEMO-005", "管理者", true, "STAFF", List.of("FICTIONAL-TECH-HQ")),
                employee("DEMO-006", "閲覧範囲付き管理者", true, "TEAM_LEAD", List.of()),
                employee("DEMO-007", "部署未割当社員", true, "STAFF", List.of()),
                employee("DEMO-008", "社員C", true, "STAFF", List.of("FICTIONAL-SALES-WEST")),
                employee(
                    "DEMO-009",
                    "社員D",
                    true,
                    "STAFF",
                    List.of(
                        "FICTIONAL-SALES-PLANNING",
                        "FICTIONAL-CORPORATE-SALES",
                        "FICTIONAL-QUALITY")),
                employee(
                    "DEMO-010", "同期サンプル社員", true, "STAFF", List.of("FICTIONAL-APP-DEVELOPMENT")),
                employee("DEMO-012", "技術本部長", true, "DIVISION_HEAD", List.of("FICTIONAL-TECH-HQ")),
                employee(
                    "DEMO-013", "東日本営業課長", true, "SECTION_HEAD", List.of("FICTIONAL-SALES-EAST")),
                employee(
                    "DEMO-014", "主任", true, "TEAM_LEAD", List.of("FICTIONAL-APP-DEVELOPMENT"))));
    for (var change : changes) {
      int index = -1;
      for (int i = 0; i < employees.size(); i++) {
        if (employees.get(i).code().equals(change.code())) index = i;
      }
      if (index < 0) throw new IllegalArgumentException("The test code must already exist.");
      employees.set(index, change);
    }
    return new OrganizationSnapshot(true, departments, employees);
  }

  private static Employee employee(
      String code, String name, boolean active, String position, List<String> departments) {
    return new Employee(code, name, active, true, position, departments);
  }

  private static Response responseFrom(OrganizationSnapshot snapshot) {
    var departments =
        snapshot.departments().stream()
            .map(
                department ->
                    new DepartmentRow(
                        department.code(),
                        department.name(),
                        true,
                        department.parentCode(),
                        department.active()))
            .toList();
    var employees =
        snapshot.employees().stream()
            .map(
                employee ->
                    new EmployeeRow(
                        employee.code(),
                        employee.displayName(),
                        employee.active(),
                        true,
                        null,
                        employee.positionCodePresent(),
                        employee.positionCode(),
                        employee.departmentCodes()))
            .toList();
    return new Response(true, departments, employees);
  }

  private static Response withEmployee(
      Response response, String code, UnaryOperator<EmployeeRow> update) {
    var employees =
        response.employees().stream()
            .map(employee -> employee.code().equals(code) ? update.apply(employee) : employee)
            .toList();
    return new Response(response.complete(), response.departments(), employees);
  }

  private static EmployeeRow withAffiliations(EmployeeRow row, List<String> affiliations) {
    return new EmployeeRow(
        row.code(),
        row.displayName(),
        row.validity(),
        row.retirementDateFieldPresent(),
        row.retirementDate(),
        row.positionCodeFieldPresent(),
        row.positionCode(),
        affiliations);
  }

  private long membershipCount(String employeeId) {
    return jdbc.sql(
            "SELECT count(*) FROM employee_department_memberships "
                + "WHERE employee_id = CAST(:id AS uuid) AND active")
        .param("id", employeeId)
        .query(Long.class)
        .single();
  }

  private boolean employeeIsActive(String employeeId) {
    return jdbc.sql("SELECT active FROM employees WHERE id = CAST(:id AS uuid)")
        .param("id", employeeId)
        .query(Boolean.class)
        .single();
  }

  private long automaticScopeCount(String viewerId) {
    return jdbc.sql(
            "SELECT count(*) FROM department_sync_view_grants "
                + "WHERE viewer_id = CAST(:id AS uuid)")
        .param("id", viewerId)
        .query(Long.class)
        .single();
  }

  private List<String> automaticScopeNames(String viewerId) {
    return jdbc.sql(
            "SELECT department.display_name FROM department_sync_view_grants grant_row "
                + "JOIN departments department ON department.id = grant_row.department_id "
                + "WHERE grant_row.viewer_id = CAST(:id AS uuid) "
                + "ORDER BY department.display_name")
        .param("id", viewerId)
        .query(String.class)
        .list();
  }

  private long manualScopeCount(String viewerId) {
    return jdbc.sql(
            "SELECT count(*) FROM department_view_grants " + "WHERE viewer_id = CAST(:id AS uuid)")
        .param("id", viewerId)
        .query(Long.class)
        .single();
  }

  private long sourceDepartmentCount() {
    return jdbc.sql("SELECT count(*) FROM departments WHERE source_department_code IS NOT NULL")
        .query(Long.class)
        .single();
  }

  private long unassignedDepartmentCount() {
    return jdbc.sql(
            "SELECT count(*) FROM departments "
                + "WHERE source_department_code IS NOT NULL AND display_name LIKE '% / 未割当'")
        .query(Long.class)
        .single();
  }

  private long countSourceEmployee(String sourceCode) {
    return jdbc.sql("SELECT count(*) FROM employees WHERE source_employee_code = :code")
        .param("code", sourceCode)
        .query(Long.class)
        .single();
  }

  private String employeeIdBySourceCode(String sourceCode) {
    return jdbc.sql("SELECT id FROM employees WHERE source_employee_code = :code")
        .param("code", sourceCode)
        .query(UUID.class)
        .single()
        .toString();
  }

  private String departmentIdByName(String departmentName) {
    return jdbc.sql("SELECT id FROM departments WHERE display_name = :name")
        .param("name", departmentName)
        .query(String.class)
        .single();
  }

  private long count(String table, String column, String employeeId) {
    return jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + column + " = CAST(:id AS uuid)")
        .param("id", employeeId)
        .query(Long.class)
        .single();
  }

  private static JsonNode employee(JsonNode directory, String id) {
    for (var employee : directory.path("employees")) {
      if (employee.path("id").stringValue().equals(id)) return employee;
    }
    throw new AssertionError("The employee was not present in the directory.");
  }

  private void assertChanged(String path, String bearer, String method, boolean changed)
      throws Exception {
    var response = send(path, bearer, null, method);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("changed").booleanValue()).isEqualTo(changed);
  }
}
