package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import jp.example.attendance.organization.OrganizationSnapshot;
import jp.example.attendance.organization.OrganizationSnapshotSource;
import jp.example.attendance.organization.OrganizationSyncService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;

class PendingIdentityApiIT extends PostgresApiTestSupport {
  private static final String SYNC = "/api/v1/admin/organization-sync";
  private static final String PENDING_ID = "20000000-0000-4000-8000-000000000011";
  private static final String PENDING_TENANT = "10000000-0000-4000-8000-000000000001";
  private static final String PENDING_OBJECT = PENDING_ID;
  private static final String PENDING_EMAIL = "new.hire@example.invalid";
  private static final String OFFICIAL_ID = "00000000-0000-4000-8000-000000000015";

  @Autowired OrganizationSyncService synchronizer;
  @Autowired OrganizationSnapshotSource snapshotSource;

  @Test
  void qrFirstPendingEmployeeKeepsTheSameDailyPunchAndHistoryAfterSync() throws Exception {
    clock.set("2026-10-08T09:10:00Z");
    // Simulate a stale roster where employee A still owns the email reused by new employee B.
    jdbc.sql("UPDATE employees SET source_email_normalized = :email WHERE id = :id")
        .param("email", PENDING_EMAIL)
        .param("id", UUID.fromString(A_ID))
        .update();
    String token = issueQrToken();
    JsonNode profile = body(send("/api/v1/me", ZAC_PENDING, null));
    assertThat(profile.path("zacStatus").stringValue()).isEqualTo("pending");
    assertThat(profile.path("administrator").booleanValue()).isFalse();
    assertThat(profile.path("canViewTeamAttendance").booleanValue()).isFalse();
    assertThat(profile.path("canViewEventAttendance").booleanValue()).isFalse();

    UUID pendingId = pendingId();
    assertThat(
            jdbc.sql("SELECT count(*) FROM employee_external_identities WHERE id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    var first = send(BASE, ZAC_PENDING, qrBody(token));
    assertThat(first.statusCode()).isEqualTo(201);
    assertThat(body(first).path("date").stringValue()).isEqualTo("2026-10-08");
    clock.set("2026-10-08T10:10:00Z");
    var retry = send(BASE, ZAC_PENDING, qrBody(token));
    assertThat(retry.statusCode()).isEqualTo(200);
    assertThat(body(retry)).isEqualTo(body(first));
    assertThat(body(send(BASE + "?month=2026-10", ZAC_PENDING, null)).path("items").get(0))
        .isEqualTo(body(first));
    assertThat(
            jdbc.sql("SELECT count(*) FROM employee_external_identities WHERE id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM employee_external_identities "
                        + "WHERE id = :id AND state = 'pending' AND employee_id IS NULL")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id")
                .param("id", UUID.fromString(A_ID))
                .query(Long.class)
                .single())
        .isZero();
    assertThat(employeeExists(pendingId)).isFalse();

    assertThat(send("/api/v1/team-attendance", ZAC_PENDING, null).statusCode()).isEqualTo(403);
    assertThat(send("/api/v1/team-attendance?date=2026-10-08", MANAGER, null).body())
        .doesNotContain("架空の新入社員");
    assertThat(
            send(
                    "/api/v1/access-log-reconciliation?from=2026-10-08&to=2026-10-08",
                    ZAC_PENDING,
                    null)
                .statusCode())
        .isEqualTo(403);
    assertThat(send(SYNC, ZAC_PENDING, "{}", "POST").statusCode()).isEqualTo(403);
    var event =
        body(
            send(
                "/api/v1/admin/events",
                ADMIN,
                "{\"name\":\"架空の同期前確認\",\"startDate\":\"2026-10-08\"}"));
    String occurrenceId = event.path("occurrences").get(0).path("id").stringValue();
    String eventQr =
        body(send("/api/v1/admin/event-occurrences/" + occurrenceId + "/qr", ADMIN, null, "POST"))
            .path("current")
            .path("token")
            .stringValue();
    var eventCsv =
        send(
            "/api/v1/event-attendance/occurrences/" + occurrenceId + "/export?date=2026-10-08",
            ORGANIZER,
            null);
    assertThat(eventCsv.statusCode()).isEqualTo(200);
    assertThat(eventCsv.body()).doesNotContain("架空の新入社員");
    assertThat(
            send(
                    "/api/v1/me/event-attendances",
                    ZAC_PENDING,
                    "{\"occurrenceId\":\"" + occurrenceId + "\",\"qrToken\":\"" + eventQr + "\"}")
                .statusCode())
        .isEqualTo(403);

    var sync = send(SYNC, ADMIN, "{}", "POST");
    assertThat(sync.statusCode()).isEqualTo(200);
    assertThat(body(sync).path("externalIdentitiesLinked").intValue()).isEqualTo(1);
    assertThat(body(sync).path("duplicateCheckInsMerged").intValue()).isZero();
    assertThat(
            jdbc.sql("SELECT id FROM employees WHERE source_employee_code = 'DEMO-011'")
                .query(UUID.class)
                .single())
        .isEqualTo(pendingId);
    assertThat(pendingId).isNotEqualTo(UUID.fromString(A_ID));
    assertThat(employeeExists(pendingId)).isTrue();
    assertThat(
            jdbc.sql("SELECT count(*) FROM employee_administrators WHERE employee_id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM event_organizers WHERE employee_id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM department_view_grants WHERE viewer_id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM department_sync_view_grants WHERE viewer_id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(body(send("/api/v1/me", ZAC_PENDING, null)).path("zacStatus").stringValue())
        .isEqualTo("linked");
    assertThat(body(send(BASE + "?month=2026-10", ZAC_PENDING, null)).path("items").get(0))
        .isEqualTo(body(first));
    assertThat(send(BASE, ZAC_PENDING, qrBody(token)).statusCode()).isEqualTo(200);
    assertThat(
            jdbc.sql("SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id")
                .param("id", UUID.fromString(A_ID))
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void aPendingIdentityCannotIssueOrRotateEventQrEvenForAKnownOccurrence() throws Exception {
    clock.set("2026-10-08T00:00:00Z");
    var event =
        body(
            send(
                "/api/v1/admin/events",
                ADMIN,
                "{\"name\":\"受付の権限確認\",\"startDate\":\"2026-10-08\"}"));
    var occurrence = event.path("occurrences").get(0).path("id").stringValue();
    String path = "/api/v1/admin/event-occurrences/" + occurrence + "/qr";
    assertProblem(send(path, ZAC_PENDING, null, "POST"), 403, "access_denied");
    assertProblem(
        send(path + "/rotate", ZAC_PENDING, "{\"expectedRevision\":\"1\"}"), 403, "access_denied");
    assertProblem(
        send(
            "/api/v1/admin/event-occurrences/" + UUID.randomUUID() + "/qr",
            ZAC_PENDING,
            null,
            "POST"),
        403,
        "access_denied");
    assertThat(body(send(path, ADMIN, null)).path("current").isNull()).isTrue();
    assertProblem(send(path, EMPLOYEE_A, null, "POST"), 403, "access_denied");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM event_qr_audit WHERE outcome = 'denied' AND actor_id = :actor")
                .param("actor", UUID.fromString(A_ID))
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void changingTheRosterCodeAloneDoesNotReassignTheSameExternalSubject() throws Exception {
    clock.set("2026-12-31T14:59:59Z");
    assertThat(send(BASE, ZAC_PENDING, qrBody(issueQrToken())).statusCode()).isEqualTo(201);
    UUID original = pendingId();
    OrganizationSnapshot full = snapshotSource.snapshot();
    synchronizer.synchronize(UUID.fromString(ADMIN_ID), full);
    var replacement =
        new OrganizationSnapshot(
            true,
            full.departments(),
            full.employees().stream()
                .map(
                    e ->
                        e.code().equals("DEMO-011")
                            ? new OrganizationSnapshot.Employee(
                                "DEMO-NEW", "別の社員", true, true, "STAFF", List.of(), e.sourceEmail())
                            : e)
                .toList());
    assertThat(
            synchronizer
                .synchronize(UUID.fromString(ADMIN_ID), replacement)
                .externalIdentitiesLinked())
        .isZero();
    assertThat(send(TODAY, ZAC_PENDING, null).statusCode()).isEqualTo(403);
    assertThat(
            jdbc.sql(
                    "SELECT employee_id FROM employee_external_identities WHERE state = 'disabled'")
                .query(UUID.class)
                .single())
        .isEqualTo(original);
    assertThat(jdbc.sql("SELECT employee_id FROM attendance_check_ins").query(UUID.class).single())
        .isEqualTo(original);
    synchronizer.synchronize(UUID.fromString(ADMIN_ID), full);
    assertThat(body(send(TODAY, ZAC_PENDING, null)).path("checkedAt").stringValue())
        .isEqualTo("2026-12-31T14:59:59Z");
  }

  @Test
  void anInactiveRosterMatchDoesNotDisableAnUnknownExternalIdentity() throws Exception {
    jdbc.sql("UPDATE employees SET active = false, source_email_normalized = :email WHERE id = :id")
        .param("email", PENDING_EMAIL)
        .param("id", UUID.fromString(A_ID))
        .update();
    String token = issueQrToken();

    JsonNode profile = body(send("/api/v1/me", ZAC_PENDING, null));

    assertThat(profile.path("zacStatus").stringValue()).isEqualTo("pending");
    assertThat(profile.path("displayName").stringValue()).isEqualTo("架空の新入社員");
    assertThat(send(BASE, ZAC_PENDING, qrBody(token)).statusCode()).isEqualTo(201);
    assertThat(identityState()).isEqualTo("pending");
    assertThat(
            jdbc.sql("SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id")
                .param("id", UUID.fromString(A_ID))
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void linksToExistingFormalEmployeeKeepsTheEarliestSameDayPunchAndCountsTheMerge()
      throws Exception {
    clock.set("2026-10-08T09:10:00Z");
    send("/api/v1/me", ZAC_PENDING, null);
    UUID pendingId = pendingId();
    UUID formalId = UUID.fromString(OFFICIAL_ID);
    jdbc.sql(
            "INSERT INTO employees (id, source_employee_code, display_name, active, "
                + "source_position_code, source_email_normalized) VALUES (:id, 'DEMO-011', "
                + "'架空の新入社員', true, NULL, :email)")
        .param("id", formalId)
        .param("email", PENDING_EMAIL)
        .update();
    jdbc.sql(
            "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                + "VALUES (:id, DATE '2026-10-08', TIMESTAMPTZ '2026-10-08 09:10:00Z'), "
                + "(:formal, DATE '2026-10-08', TIMESTAMPTZ '2026-10-08 08:00:00Z')")
        .param("id", pendingId)
        .param("formal", formalId)
        .update();

    var result = synchronizer.synchronize(UUID.fromString(ADMIN_ID), snapshotSource.snapshot());

    assertThat(result.externalIdentitiesLinked()).isEqualTo(1);
    assertThat(result.duplicateCheckInsMerged()).isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT employee_id FROM employee_external_identities "
                        + "WHERE tenant_id = CAST(:tenant AS uuid) AND object_id = CAST(:object AS uuid)")
                .param("tenant", PENDING_TENANT)
                .param("object", PENDING_OBJECT)
                .query(UUID.class)
                .single())
        .isEqualTo(formalId);
    assertThat(
            jdbc.sql(
                    "SELECT employee_id, checked_at FROM attendance_check_ins "
                        + "WHERE attendance_date = DATE '2026-10-08'")
                .query(
                    (row, index) ->
                        new CheckInRow(
                            row.getObject("employee_id", UUID.class),
                            row.getObject("checked_at", OffsetDateTime.class).toInstant()))
                .list())
        .containsExactly(new CheckInRow(formalId, Instant.parse("2026-10-08T08:00:00Z")));
    assertThat(
            jdbc.sql(
                    "SELECT merged_check_in_count FROM employee_external_identities "
                        + "WHERE tenant_id = CAST(:tenant AS uuid) AND object_id = CAST(:object AS uuid)")
                .param("tenant", PENDING_TENANT)
                .param("object", PENDING_OBJECT)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void serializesConcurrentPendingPunchesWithTheSnapshotLink() throws Exception {
    clock.set("2026-10-08T09:10:00Z");
    send("/api/v1/me", ZAC_PENDING, null);
    UUID pendingId = pendingId();
    String token = issueQrToken();

    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var workers = Executors.newFixedThreadPool(3)) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.createStatement()) {
        statement.execute("LOCK TABLE attendance_check_ins IN SHARE MODE");
      }

      var first = workers.submit(() -> send(BASE, ZAC_PENDING, qrBody(token)));
      try {
        awaitWaitingStatements(observer, "INSERT INTO attendance_check_ins%", 1);
        var sync =
            workers.submit(
                () ->
                    synchronizer.synchronize(UUID.fromString(ADMIN_ID), snapshotSource.snapshot()));
        awaitWaitingStatements(observer, "SELECT pg_advisory_xact_lock(%182845)%", 1);
        var second = workers.submit(() -> send(BASE, ZAC_PENDING, qrBody(token)));
        blocker.commit();

        var firstResponse = first.get(10, TimeUnit.SECONDS);
        var secondResponse = second.get(10, TimeUnit.SECONDS);
        var syncResult = sync.get(10, TimeUnit.SECONDS);
        assertThat(List.of(firstResponse.statusCode(), secondResponse.statusCode()))
            .containsExactlyInAnyOrder(200, 201);
        assertThat(body(firstResponse)).isEqualTo(body(secondResponse));
        assertThat(syncResult.externalIdentitiesLinked()).isEqualTo(1);
      } finally {
        if (!blocker.getAutoCommit()) blocker.rollback();
      }
    }

    assertThat(identityState()).isEqualTo("linked");
    UUID linkedEmployee = linkedEmployeeId();
    assertThat(linkedEmployee).isEqualTo(pendingId);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id "
                        + "AND attendance_date = DATE '2026-10-08'")
                .param("id", linkedEmployee)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(body(send(BASE + "?month=2026-10", ZAC_PENDING, null)).path("items").size())
        .isEqualTo(1);
  }

  @Test
  void ambiguousMissingOrConflictingEmailMatchesRemainPending() throws Exception {
    send("/api/v1/me", ZAC_PENDING, null);
    UUID pendingId = pendingId();
    OrganizationSnapshot base = snapshotSource.snapshot();

    var duplicateEmployees = new ArrayList<>(base.employees());
    var newHire =
        duplicateEmployees.stream()
            .filter(employee -> employee.code().equals("DEMO-011"))
            .findFirst()
            .orElseThrow();
    duplicateEmployees.add(
        new OrganizationSnapshot.Employee(
            "DEMO-015", "別の架空社員", true, true, null, newHire.departmentCodes(), PENDING_EMAIL));
    var duplicateSnapshot = new OrganizationSnapshot(true, base.departments(), duplicateEmployees);
    assertThat(
            synchronizer
                .synchronize(UUID.fromString(ADMIN_ID), duplicateSnapshot)
                .externalIdentitiesLinked())
        .isZero();
    assertThat(identityState()).isEqualTo("pending");

    var noCandidateEmployees =
        base.employees().stream()
            .map(
                employee ->
                    employee.code().equals("DEMO-011")
                        ? new OrganizationSnapshot.Employee(
                            employee.code(),
                            employee.displayName(),
                            employee.active(),
                            employee.positionCodePresent(),
                            employee.positionCode(),
                            employee.departmentCodes(),
                            "different.person@example.invalid")
                        : employee)
            .toList();
    var noCandidateSnapshot =
        new OrganizationSnapshot(true, base.departments(), noCandidateEmployees);
    assertThat(
            synchronizer
                .synchronize(UUID.fromString(ADMIN_ID), noCandidateSnapshot)
                .externalIdentitiesLinked())
        .isZero();
    assertThat(identityState()).isEqualTo("pending");

    var missingSourceEmailEmployees =
        base.employees().stream()
            .map(
                employee ->
                    employee.code().equals("DEMO-011")
                        ? new OrganizationSnapshot.Employee(
                            employee.code(),
                            employee.displayName(),
                            employee.active(),
                            employee.positionCodePresent(),
                            employee.positionCode(),
                            employee.departmentCodes(),
                            null)
                        : employee)
            .toList();
    var missingSourceEmail =
        new OrganizationSnapshot(true, base.departments(), missingSourceEmailEmployees);
    assertThat(
            synchronizer
                .synchronize(UUID.fromString(ADMIN_ID), missingSourceEmail)
                .externalIdentitiesLinked())
        .isZero();
    assertThat(identityState()).isEqualTo("pending");

    jdbc.sql(
            "UPDATE employee_external_identities SET verified_email_normalized = NULL WHERE id = :id")
        .param("id", pendingId)
        .update();
    assertThat(synchronizer.synchronize(UUID.fromString(ADMIN_ID), base).externalIdentitiesLinked())
        .isZero();
    assertThat(identityState()).isEqualTo("pending");

    jdbc.sql(
            "UPDATE employee_external_identities SET verified_email_normalized = :email WHERE id = :id")
        .param("email", PENDING_EMAIL)
        .param("id", pendingId)
        .update();
    jdbc.sql(
            "UPDATE employees SET source_email_normalized = NULL "
                + "WHERE source_employee_code = 'DEMO-015'")
        .update();
    UUID existingEmployeeId =
        jdbc.sql("SELECT id FROM employees WHERE source_employee_code = 'DEMO-011'")
            .query(UUID.class)
            .single();
    jdbc.sql(
            "INSERT INTO employee_external_identities "
                + "(id, tenant_id, object_id, state, employee_id, verified_email_normalized, display_name, linked_at) "
                + "VALUES (:id, CAST(:tenant AS uuid), CAST(:object AS uuid), 'linked', :employee, NULL, '既存の架空ID', now())")
        .param("id", UUID.randomUUID())
        .param("tenant", "10000000-0000-4000-8000-000000000009")
        .param("object", "20000000-0000-4000-8000-000000000009")
        .param("employee", existingEmployeeId)
        .update();
    assertThat(synchronizer.synchronize(UUID.fromString(ADMIN_ID), base).externalIdentitiesLinked())
        .isZero();
    assertThat(identityState()).isEqualTo("pending");
  }

  @Test
  void syncDeactivationKeepsIdentityTombstoneAndRejectsBothQrScopes() throws Exception {
    clock.set("2026-10-08T09:10:00Z");
    send("/api/v1/me", ZAC_PENDING, null);
    UUID pendingId = pendingId();
    synchronizer.synchronize(UUID.fromString(ADMIN_ID), snapshotSource.snapshot());
    assertThat(body(send("/api/v1/me", ZAC_PENDING, null)).path("zacStatus").stringValue())
        .isEqualTo("linked");

    OrganizationSnapshot full = snapshotSource.snapshot();
    var withoutNewHire =
        new OrganizationSnapshot(
            true,
            full.departments(),
            full.employees().stream()
                .filter(employee -> !employee.code().equals("DEMO-011"))
                .toList());
    synchronizer.synchronize(UUID.fromString(ADMIN_ID), withoutNewHire);

    assertThat(send(BASE, ZAC_PENDING, qrBody(issueQrToken())).statusCode()).isEqualTo(403);
    assertThat(
            send(
                    "/api/v1/me/event-attendances",
                    ZAC_PENDING,
                    "{\"occurrenceId\":\"invalid\",\"qrToken\":\"bad\"}")
                .statusCode())
        .isEqualTo(403);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM employee_external_identities WHERE id = :id "
                        + "AND state = 'disabled' AND employee_id = :employee")
                .param("id", pendingId)
                .param("employee", pendingId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM employee_external_identities WHERE tenant_id = "
                        + "CAST(:tenant AS uuid) AND object_id = CAST(:object AS uuid)")
                .param("tenant", PENDING_TENANT)
                .param("object", PENDING_OBJECT)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void aFailureAfterCheckInMergeRollsBackTheWholeOrganizationSync() throws Exception {
    clock.set("2026-10-08T09:10:00Z");
    send("/api/v1/me", ZAC_PENDING, null);
    UUID pendingId = pendingId();
    UUID formalId = UUID.fromString(OFFICIAL_ID);
    jdbc.sql(
            "INSERT INTO employees (id, source_employee_code, display_name, active, "
                + "source_position_code, source_email_normalized) VALUES (:id, 'DEMO-011', "
                + "'架空の新入社員', true, NULL, :email)")
        .param("id", formalId)
        .param("email", PENDING_EMAIL)
        .update();
    jdbc.sql(
            "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                + "VALUES (:id, DATE '2026-10-08', TIMESTAMPTZ '2026-10-08 09:10:00Z'), "
                + "(:formal, DATE '2026-10-08', TIMESTAMPTZ '2026-10-08 08:00:00Z')")
        .param("id", pendingId)
        .param("formal", formalId)
        .update();
    jdbc.sql(
            "CREATE OR REPLACE FUNCTION fail_pending_identity_link() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'test rollback'; END; $$")
        .update();
    jdbc.sql(
            "CREATE TRIGGER fail_pending_identity_link BEFORE UPDATE ON employee_external_identities "
                + "FOR EACH ROW WHEN (OLD.state = 'pending' AND NEW.state = 'linked') "
                + "EXECUTE FUNCTION fail_pending_identity_link()")
        .update();
    try {
      assertThatThrownBy(
              () -> synchronizer.synchronize(UUID.fromString(ADMIN_ID), snapshotSource.snapshot()))
          .isInstanceOf(DataAccessException.class);
    } finally {
      jdbc.sql("DROP TRIGGER IF EXISTS fail_pending_identity_link ON employee_external_identities")
          .update();
      jdbc.sql("DROP FUNCTION IF EXISTS fail_pending_identity_link() CASCADE").update();
    }
    assertThat(identityState()).isEqualTo("pending");
    assertThat(
            jdbc.sql("SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id "
                        + "AND checked_at = TIMESTAMPTZ '2026-10-08 09:10:00Z'")
                .param("id", pendingId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM attendance_check_ins WHERE employee_id = :id "
                        + "AND checked_at = TIMESTAMPTZ '2026-10-08 08:00:00Z'")
                .param("id", formalId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  private UUID pendingId() {
    return jdbc.sql(
            "SELECT id FROM employee_external_identities WHERE tenant_id = CAST(:tenant AS uuid) "
                + "AND object_id = CAST(:object AS uuid)")
        .param("tenant", PENDING_TENANT)
        .param("object", PENDING_OBJECT)
        .query(UUID.class)
        .single();
  }

  private String identityState() {
    return jdbc.sql("SELECT state FROM employee_external_identities WHERE id = :id")
        .param("id", pendingId())
        .query(String.class)
        .single();
  }

  private UUID linkedEmployeeId() {
    return jdbc.sql(
            "SELECT employee_id FROM employee_external_identities WHERE tenant_id = CAST(:tenant AS uuid) "
                + "AND object_id = CAST(:object AS uuid)")
        .param("tenant", PENDING_TENANT)
        .param("object", PENDING_OBJECT)
        .query(UUID.class)
        .single();
  }

  private boolean employeeExists(UUID id) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM employees WHERE id = :id)")
        .param("id", id)
        .query(Boolean.class)
        .single();
  }

  private record CheckInRow(UUID employeeId, Instant checkedAt) {}
}
