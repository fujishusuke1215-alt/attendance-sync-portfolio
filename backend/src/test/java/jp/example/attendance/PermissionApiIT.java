package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PermissionApiIT extends PostgresApiTestSupport {
  private static final String EVENT_ORGANIZER = "/event-organizer";

  @Test
  void onlyActiveAdministratorsCanSetTheOrganizerRoleIncludingTheirOwn() throws Exception {
    String self = PERMISSION_TARGET + ADMIN_ID + EVENT_ORGANIZER;
    String target = PERMISSION_TARGET + A_ID + EVENT_ORGANIZER;
    long start = latestAuditId();
    assertUnauthorized(send(target, null, null, "PUT"));
    assertUnauthorized(send(target, null, null, "DELETE"));
    assertProblem(send(target, MANAGER, null, "PUT"), 403, "access_denied");
    assertProblem(send(target, ORGANIZER, null, "DELETE"), 403, "access_denied");
    assertProblem(
        send(PERMISSION_TARGET + "invalid" + EVENT_ORGANIZER, ADMIN, null, "PUT"),
        400,
        "invalid_request");
    setEmployeeActive(A_ID, false);
    assertProblem(send(target, ADMIN, null, "PUT"), 404, "permission_target_not_found");
    assertProblem(send(target, ADMIN, null, "DELETE"), 404, "permission_target_not_found");
    setEmployeeActive(A_ID, true);

    setEmployeeActive(SCOPED_ADMIN_ID, false);
    assertProblem(send(self, SCOPED_ADMIN, null, "PUT"), 403, "access_denied");
    assertChanged(self, ADMIN, "PUT", true);
    assertChanged(self, ADMIN, "PUT", false);
    assertProfile(ADMIN, true, false);
    var directory = body(send(PERMISSIONS, ADMIN, null));
    var employee =
        StreamSupport.stream(directory.path("employees").spliterator(), false)
            .filter(entry -> ADMIN_ID.equals(entry.path("id").stringValue()))
            .findFirst()
            .orElseThrow();
    assertThat(employee.path("eventOrganizer").booleanValue()).isTrue();
    assertChanged(self, ADMIN, "DELETE", true);
    assertChanged(self, ADMIN, "DELETE", false);
    assertProfile(ADMIN, true, false);
    var entries = auditSince(start);
    assertThat(entries)
        .extracting(e -> e.path("action").stringValue() + ":" + e.path("outcome").stringValue())
        .containsExactly(
            "event_organizer_revoke:changed",
            "event_organizer_grant:changed",
            "event_organizer_grant:denied",
            "event_organizer_revoke:denied",
            "event_organizer_grant:denied");
    assertThat(entries)
        .allSatisfy(
            e -> {
              assertThat(e.path("departmentId").isNull()).isTrue();
              assertThat(e.path("occurredAt").stringValue()).isNotBlank();
            });
    assertThat(entries.getFirst().path("targetEmployeeId").stringValue()).isEqualTo(ADMIN_ID);
    assertThat(entries.get(3).path("targetEmployeeId").stringValue()).isEqualTo(A_ID);
  }

  @Test
  void authenticatesPermissionRoutesAndAuditsDeniedOperationsWithoutSecrets() throws Exception {
    long start = latestAuditId();
    String target = PERMISSION_TARGET + A_ID + "/administrator";
    assertUnauthorized(send(PERMISSIONS, null, null));
    assertUnauthorized(send(AUDIT, null, null));
    assertUnauthorized(send(target, null, null, "PUT"));
    assertThat(latestAuditId()).isEqualTo(start);

    assertProblem(send(PERMISSIONS, MANAGER, null), 403, "access_denied");
    assertProblem(send(AUDIT + "?before=invalid", MANAGER, null), 403, "access_denied");
    assertProblem(send(target, MANAGER, null, "PUT"), 403, "access_denied");
    assertProblem(
        send(
            PERMISSION_TARGET + A_ID + "/view-grants/never-store-this-value",
            EMPLOYEE_B,
            null,
            "DELETE"),
        403,
        "access_denied");

    var directory = send(PERMISSIONS, ADMIN, null);
    assertThat(directory.statusCode()).isEqualTo(200);
    assertThat(body(directory).path("actorId").stringValue()).isEqualTo(ADMIN_ID);
    assertThat(body(directory).path("employees").size()).isEqualTo(14);
    assertThat(body(directory).path("departments").size()).isEqualTo(11);
    assertThat(directory.body()).doesNotContain("checkedAt", "qrToken", ADMIN);

    var response = send(AUDIT, ADMIN, null);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).doesNotContain(MANAGER, EMPLOYEE_B, "never-store-this-value");
    var entries = auditSince(start);
    assertThat(entries).hasSize(4);
    assertThat(entries.get(0).path("actorName").stringValue()).isEqualTo("社員B");
    assertThat(entries.get(0).path("targetEmployeeId").stringValue()).isEqualTo(A_ID);
    assertThat(entries.get(0).path("departmentId").isNull()).isTrue();
    assertThat(entries.get(0).path("action").stringValue()).isEqualTo("view_revoke");
    assertThat(entries.get(1).path("action").stringValue()).isEqualTo("administrator_grant");
    assertThat(entries.get(2).path("action").stringValue()).isEqualTo("audit_read");
    assertThat(entries.get(3).path("action").stringValue()).isEqualTo("permissions_read");
    assertThat(entries)
        .allSatisfy(
            entry -> {
              assertThat(entry.path("outcome").stringValue()).isEqualTo("denied");
              assertThat(Instant.parse(entry.path("occurredAt").stringValue()))
                  .isBeforeOrEqualTo(Instant.now());
            });
    assertProfile(EMPLOYEE_A, false, false);
    assertProblem(send(AUDIT + "?before=0", ADMIN, null), 400, "invalid_request");
    assertProblem(send("/api/v1/admin/recovery", ADMIN, null, "PUT"), 403, "access_denied");
  }

  @Test
  void changesAdministrativeRightsAndOverlappingDepartmentGrantsIndependently() throws Exception {
    String administrator = PERMISSION_TARGET + B_ID + "/administrator";
    String scope = PERMISSION_TARGET + B_ID + "/view-grants/";
    String team = "/api/v1/team-attendance";
    long start = latestAuditId();
    try {
      assertProblem(
          send(PERMISSION_TARGET + "invalid/administrator", ADMIN, null, "PUT"),
          400,
          "invalid_request");
      assertProblem(
          send(scope + "unknown", ADMIN, null, "PUT"), 404, "permission_target_not_found");
      assertChanged(administrator, ADMIN, "PUT", true);
      assertChanged(administrator, ADMIN, "PUT", false);
      assertProfile(EMPLOYEE_B, true, false);
      assertProblem(send(team, EMPLOYEE_B, null), 403, "access_denied");

      assertChanged(scope + "service", ADMIN, "PUT", true);
      assertChanged(scope + "support", ADMIN, "PUT", true);
      assertChanged(scope + "support", ADMIN, "DELETE", true);
      assertProfile(EMPLOYEE_B, true, true);
      var names =
          membersOf(send(team, EMPLOYEE_B, null)).stream()
              .map(member -> member.path("displayName").stringValue())
              .toList();
      assertThat(names)
          .containsExactlyInAnyOrder(
              "社員A", "社員B", "社員C", "社員D", "法人営業部長", "管理者（役職による閲覧権限なし）", "技術本部長", "東日本営業課長", "主任");

      assertChanged(administrator, ADMIN, "DELETE", true);
      assertProfile(EMPLOYEE_B, false, true);
      assertThat(send(team, EMPLOYEE_B, null).statusCode()).isEqualTo(200);
      assertChanged(scope + "service", ADMIN, "DELETE", true);
      assertChanged(scope + "service", ADMIN, "DELETE", false);
      assertProblem(send(team, EMPLOYEE_B, null), 403, "access_denied");
      var entries = auditSince(start);
      assertThat(entries)
          .extracting(entry -> entry.path("action").stringValue())
          .containsExactly(
              "view_revoke",
              "administrator_revoke",
              "view_revoke",
              "view_grant",
              "view_grant",
              "administrator_grant");
      assertThat(entries)
          .allSatisfy(
              entry -> {
                assertThat(entry.path("actorId").stringValue()).isEqualTo(ADMIN_ID);
                assertThat(entry.path("targetEmployeeId").stringValue()).isEqualTo(B_ID);
                assertThat(entry.path("outcome").stringValue()).isEqualTo("changed");
              });
      assertThat(entries.getFirst().path("departmentName").stringValue()).isEqualTo("全社");
    } finally {
      jdbc.sql("DELETE FROM department_view_grants WHERE viewer_id = CAST(:id AS uuid)")
          .param("id", B_ID)
          .update();
      jdbc.sql("DELETE FROM employee_administrators WHERE employee_id = CAST(:id AS uuid)")
          .param("id", B_ID)
          .update();
    }
  }

  @Test
  void grantsAndRevokesTheSeededWestSalesDepartment() throws Exception {
    String scope = PERMISSION_TARGET + B_ID + "/view-grants/";
    String west = scope + "sales_west";
    assertProblem(send(scope + "_west", ADMIN, null, "PUT"), 400, "invalid_request");
    assertChanged(west, ADMIN, "PUT", true);
    assertChanged(west, ADMIN, "PUT", false);
    var team = send("/api/v1/team-attendance", EMPLOYEE_B, null);
    assertThat(team.statusCode()).isEqualTo(200);
    assertThat(membersOf(team))
        .extracting(member -> member.path("displayName").stringValue())
        .containsExactly("社員C");
    assertChanged(west, ADMIN, "DELETE", true);
    assertProfile(EMPLOYEE_B, false, false);
  }

  @Test
  void inactiveDepartmentsAllowRemovingOldGrantsButRejectNewOnes() throws Exception {
    String existing = PERMISSION_TARGET + B_ID + "/view-grants/app_development";
    String fresh = PERMISSION_TARGET + A_ID + "/view-grants/app_development";
    long start = latestAuditId();
    assertChanged(existing, ADMIN, "PUT", true);
    assertProfile(EMPLOYEE_B, false, true);
    jdbc.sql("UPDATE departments SET active = false WHERE id = 'app_development'").update();
    assertProfile(EMPLOYEE_B, false, false);

    var departments = body(send(PERMISSIONS, ADMIN, null)).path("departments");
    var inactive =
        StreamSupport.stream(departments.spliterator(), false)
            .filter(entry -> "app_development".equals(entry.path("id").stringValue()))
            .findFirst()
            .orElseThrow();
    assertThat(inactive.path("active").booleanValue()).isFalse();
    assertProblem(send(fresh, ADMIN, null, "PUT"), 404, "permission_target_not_found");
    assertChanged(existing, ADMIN, "DELETE", true);
    assertChanged(existing, ADMIN, "DELETE", false);
    assertThat(auditSince(start))
        .extracting(entry -> entry.path("action").stringValue())
        .containsExactly("view_revoke", "view_grant");
    jdbc.sql("UPDATE departments SET active = true WHERE id = 'app_development'").update();
    assertProfile(EMPLOYEE_A, false, false);
    assertProfile(EMPLOYEE_B, false, false);
  }

  @Test
  void allowsSelfRevocationButProtectsTheLastActiveAdministrator() throws Exception {
    String original = PERMISSION_TARGET + ADMIN_ID + "/administrator";
    String other = PERMISSION_TARGET + SCOPED_ADMIN_ID + "/administrator";
    long start = latestAuditId();
    try {
      setEmployeeActive(SCOPED_ADMIN_ID, false);
      assertProblem(send(original, ADMIN, null, "DELETE"), 409, "last_administrator");
      setEmployeeActive(SCOPED_ADMIN_ID, true);
      assertChanged(original, ADMIN, "DELETE", true);
      assertProfile(ADMIN, false, false);
      assertProblem(send(PERMISSIONS, ADMIN, null), 403, "access_denied");
      assertProblem(send(other, SCOPED_ADMIN, null, "DELETE"), 409, "last_administrator");
      var entries = auditSince(start, SCOPED_ADMIN);
      assertThat(entries)
          .extracting(entry -> entry.path("outcome").stringValue())
          .containsExactly("blocked", "denied", "changed", "blocked");
      assertThat(entries.getFirst().path("actorId").stringValue()).isEqualTo(SCOPED_ADMIN_ID);
      assertThat(entries.getFirst().path("targetEmployeeId").stringValue())
          .isEqualTo(SCOPED_ADMIN_ID);
    } finally {
      setEmployeeActive(SCOPED_ADMIN_ID, true);
      restoreDemoAdministrators();
    }
  }

  @Test
  void concurrentSelfRevocationsLeaveOneAdministratorAndOneSuccessfulAuditEntry() throws Exception {
    long start = latestAuditId();
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.createStatement()) {
        statement.execute("LOCK TABLE employee_administrators IN SHARE ROW EXCLUSIVE MODE");
      }
      var first =
          pool.submit(
              () -> send(PERMISSION_TARGET + ADMIN_ID + "/administrator", ADMIN, null, "DELETE"));
      var second =
          pool.submit(
              () ->
                  send(
                      PERMISSION_TARGET + SCOPED_ADMIN_ID + "/administrator",
                      SCOPED_ADMIN,
                      null,
                      "DELETE"));
      try {
        awaitWaitingStatements(observer, "LOCK TABLE employee_administrators%");
      } finally {
        blocker.commit();
      }
      var responses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
      assertThat(responses)
          .extracting(HttpResponse::statusCode)
          .containsExactlyInAnyOrder(200, 409);
      assertProblem(
          responses.stream()
              .filter(response -> response.statusCode() == 409)
              .findFirst()
              .orElseThrow(),
          409,
          "last_administrator");
      assertThat(
              jdbc.sql(
                      "SELECT COUNT(*) FROM employee_administrators a JOIN employees e ON e.id = a.employee_id AND e.active")
                  .query(Long.class)
                  .single())
          .isEqualTo(1);
      String survivor = responses.getFirst().statusCode() == 409 ? ADMIN : SCOPED_ADMIN;
      var entries = auditSince(start, survivor);
      assertThat(entries)
          .extracting(entry -> entry.path("outcome").stringValue())
          .containsExactly("blocked", "changed");
    } finally {
      restoreDemoAdministrators();
    }
  }

  @Test
  void rollsBackPermissionChangesIfTheSuccessAuditCannotBeStored() throws Exception {
    long start = latestAuditId();
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "ALTER TABLE permission_audit ADD CONSTRAINT test_reject_changes CHECK (outcome <> 'changed') NOT VALID");
      try {
        assertProblem(
            send(PERMISSION_TARGET + A_ID + "/administrator", ADMIN, null, "PUT"),
            500,
            "storage_error");
        assertProblem(
            send(PERMISSION_TARGET + A_ID + "/view-grants/operations", ADMIN, null, "PUT"),
            500,
            "storage_error");
        assertProblem(
            send(PERMISSION_TARGET + A_ID + EVENT_ORGANIZER, ADMIN, null, "PUT"),
            500,
            "storage_error");
        assertProblem(
            send(
                PERMISSION_TARGET + "00000000-0000-4000-8000-000000000010" + EVENT_ORGANIZER,
                ADMIN,
                null,
                "DELETE"),
            500,
            "storage_error");
      } finally {
        statement.executeUpdate("ALTER TABLE permission_audit DROP CONSTRAINT test_reject_changes");
      }
    }
    assertProfile(EMPLOYEE_A, false, false);
    assertThat(
            body(send("/api/v1/me", EMPLOYEE_A, null))
                .path("canViewEventAttendance")
                .booleanValue())
        .isFalse();
    assertThat(
            body(send("/api/v1/me", ORGANIZER, null)).path("canViewEventAttendance").booleanValue())
        .isTrue();
    assertThat(latestAuditId()).isEqualTo(start);
  }

  @Test
  void pagesAuditWithoutRepeatingEntriesWhenMoreOperationsArrive() throws Exception {
    long start = latestAuditId();
    for (int i = 0; i < 26; i++) {
      assertProblem(send(PERMISSIONS, EMPLOYEE_A, null), 403, "access_denied");
    }
    var firstPage = body(send(AUDIT, ADMIN, null));
    assertThat(firstPage.path("entries").size()).isEqualTo(25);
    String cursor = firstPage.path("nextBefore").stringValue();
    assertThat(cursor).isEqualTo(firstPage.path("entries").get(24).path("id").stringValue());
    assertProblem(send(PERMISSIONS, EMPLOYEE_B, null), 403, "access_denied");
    var older = body(send(AUDIT + "?before=" + cursor, ADMIN, null)).path("entries");
    assertThat(older.get(0).path("actorId").stringValue()).isEqualTo(A_ID);
    long firstOlder = Long.parseLong(older.get(0).path("id").stringValue());
    assertThat(firstOlder).isGreaterThan(start).isLessThan(Long.parseLong(cursor));
    if (older.size() > 1) {
      assertThat(Long.parseLong(older.get(1).path("id").stringValue())).isLessThanOrEqualTo(start);
    }
  }

  private void assertChanged(String path, String bearer, String method, boolean changed)
      throws Exception {
    var response = send(path, bearer, null, method);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("changed").booleanValue()).isEqualTo(changed);
  }

  private long latestAuditId() {
    return jdbc.sql("SELECT COALESCE(MAX(id), 0) FROM permission_audit").query(Long.class).single();
  }

  private List<JsonNode> auditSince(long id) throws Exception {
    return auditSince(id, ADMIN);
  }

  private List<JsonNode> auditSince(long id, String bearer) throws Exception {
    var response = send(AUDIT, bearer, null);
    assertThat(response.statusCode()).isEqualTo(200);
    var entries = new ArrayList<JsonNode>();
    body(response)
        .path("entries")
        .forEach(
            entry -> {
              if (Long.parseLong(entry.path("id").stringValue()) > id) entries.add(entry);
            });
    return entries;
  }

  private void setEmployeeActive(String id, boolean active) {
    jdbc.sql("UPDATE employees SET active = :active WHERE id = CAST(:id AS uuid)")
        .param("id", id)
        .param("active", active)
        .update();
  }

  private void restoreDemoAdministrators() {
    jdbc.sql(
            "INSERT INTO employee_administrators VALUES (CAST(:admin AS uuid)), (CAST(:scoped AS uuid)) ON CONFLICT DO NOTHING")
        .param("admin", ADMIN_ID)
        .param("scoped", SCOPED_ADMIN_ID)
        .update();
  }
}
