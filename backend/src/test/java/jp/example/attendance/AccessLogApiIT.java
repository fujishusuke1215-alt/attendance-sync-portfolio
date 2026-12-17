package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import jp.example.attendance.accesslog.AccessLogParsingProbe;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@Import(AccessLogParsingProbe.class)
class AccessLogApiIT extends PostgresApiTestSupport {
  private static final String IMPORTS = "/api/v1/admin/access-log-imports";
  private static final String RECONCILIATION = "/api/v1/access-log-reconciliation";
  private static final String PERIOD = "通行日時：2099/06/11 00:00 ～ 2099/06/20 23:59";

  @Test
  void managerGetsFourScopedResultsWithJstDedupeAndHolidayFiltering() throws Exception {
    addCheckIn(A_ID, "2099-06-18", "2099-06-18T09:00:00+09:00");
    addCheckIn("00000000-0000-4000-8000-000000000004", "2099-06-18", "2099-06-18T11:00:00+09:00");
    addCheckIn("00000000-0000-4000-8000-000000000009", "2099-06-18", "2099-06-18T10:00:00+09:00");
    addCheckIn("00000000-0000-4000-8000-000000000008", "2099-06-19", "2099-06-19T09:59:01+09:00");
    addCheckIn(A_ID, "2099-06-17", "2099-06-17T08:00:00+09:00");
    addCheckIn(A_ID, "2099-06-10", "2099-06-10T08:00:00+09:00");

    var uploaded = sendCsv(IMPORTS, ADMIN, primaryCsv());
    assertThat(uploaded.statusCode()).isEqualTo(200);
    assertThat(body(uploaded).path("importedEntryCount").intValue()).isEqualTo(7);
    assertThat(body(uploaded).path("unresolvedCardCount").intValue()).isEqualTo(1);
    assertThat(uploaded.body()).doesNotContain("UNKNOWN-DEMO-CARD");

    var response = send(RECONCILIATION + "?from=2099-06-10&to=2099-06-20", MANAGER, null);
    assertThat(response.statusCode()).isEqualTo(200);
    var rows = body(response).path("rows");
    assertThat(rows.size()).isEqualTo(5);
    assertThat(rows.toString()).doesNotContain("社員B", "UNKNOWN-DEMO-CARD", "unresolved");
    var dates = new java.util.ArrayList<String>();
    var employeeDays = new java.util.HashSet<String>();
    rows.forEach(
        row -> {
          dates.add(row.path("date").stringValue());
          employeeDays.add(
              row.path("employeeId").stringValue() + ":" + row.path("date").stringValue());
        });
    assertThat(dates).doesNotContain("2099-06-10", "2099-06-17", "2099-06-20");
    assertThat(employeeDays).hasSize(5);
    assertStatus(rows, "社員A", "2099-06-18", "consistent");
    assertStatus(rows, "社員C", "2099-06-18", "entry_without_check_in");
    assertStatus(rows, "社員D", "2099-06-18", "check_in_before_entry");
    assertStatus(rows, "法人営業部長", "2099-06-18", "check_in_without_entry");
    assertStatus(rows, "社員C", "2099-06-19", "consistent");
    assertThat(rows.toString()).contains("2099-06-17T15:05:00Z");
    assertThat(body(response).path("coveredPeriods").size()).isEqualTo(1);
  }

  @Test
  void permissionsSeparateScopedReconciliationFromAdministratorImports() throws Exception {
    assertUnauthorized(send(RECONCILIATION + "?from=2099-06-11&to=2099-06-20", null, null));
    assertProblem(
        send(RECONCILIATION + "?from=2099-06-11&to=2099-06-20", ADMIN, null),
        403,
        "access_scope_required");
    assertProblem(
        send(RECONCILIATION + "?from=2099-06-11&to=2099-06-20", EMPLOYEE_A, null),
        403,
        "access_scope_required");
    assertProblem(send(IMPORTS, MANAGER, null), 403, "access_denied");
    assertProblem(sendCsv(IMPORTS, MANAGER, primaryCsv()), 403, "access_denied");
    assertThat(send(IMPORTS, ADMIN, "{}").statusCode()).isEqualTo(415);

    addCheckIn("00000000-0000-4000-8000-000000000009", "2099-06-18", "2099-06-18T10:00:00+09:00");
    assertThat(sendCsv(IMPORTS, ADMIN, primaryCsv()).statusCode()).isEqualTo(200);
    var scoped = send(RECONCILIATION + "?from=2099-06-11&to=2099-06-20", SCOPED_ADMIN, null);
    assertThat(scoped.statusCode()).isEqualTo(200);
    assertThat(body(scoped).path("rows").size()).isEqualTo(1);
    assertThat(body(scoped).toString()).contains("社員D");
    assertThat(body(scoped).toString()).doesNotContain("社員A", "社員B", "社員C", "法人営業部長");
  }

  @Test
  void parsesCsvWithoutHoldingADatabaseConnection(@Autowired AccessLogParsingProbe probe)
      throws Exception {
    assertThat(sendCsv(IMPORTS, ADMIN, primaryCsv()).statusCode()).isEqualTo(200);
    assertThat(probe.connectionHeld()).isEqualTo(false);
  }

  @Test
  void rechecksAdministratorAfterWaitingToReplaceThePeriod() throws Exception {
    var original = sendCsv(IMPORTS, ADMIN, primaryCsv());
    assertThat(original.statusCode()).isEqualTo(200);
    try (var change = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      change.setAutoCommit(false);
      try (var statement =
          change.prepareStatement("DELETE FROM employee_administrators WHERE employee_id = ?")) {
        statement.setObject(1, UUID.fromString(ADMIN_ID));
        assertThat(statement.executeUpdate()).isEqualTo(1);
        var replacement = pool.submit(() -> sendCsv(IMPORTS, ADMIN, replacementCsv()));
        awaitWaitingStatements(observer, "LOCK TABLE employee_administrators IN SHARE MODE%", 1);
        change.commit();
        assertProblem(replacement.get(8, TimeUnit.SECONDS), 403, "access_denied");
      } finally {
        change.rollback();
      }
    }
    var history = body(send(IMPORTS, SCOPED_ADMIN, null));
    assertThat(history.size()).isEqualTo(1);
    assertThat(history.get(0)).isEqualTo(body(original));
    assertEmployeeEntryTime("2099-06-17T15:05:00Z");
  }

  @Test
  void serializesConcurrentReplacementsInTheSameWorkspace() throws Exception {
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.createStatement()) {
        statement.execute("LOCK TABLE access_log_entries IN SHARE MODE");
        var first = pool.submit(() -> sendCsv(IMPORTS, ADMIN, primaryCsv()));
        awaitWaitingStatements(observer, "INSERT INTO access_log_entries%", 1);
        var second = pool.submit(() -> sendCsv(IMPORTS, ADMIN, replacementCsv()));
        awaitWaitingStatements(observer, "SELECT pg_advisory_xact_lock(%", 1);
        blocker.commit();
        assertThat(first.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(second.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
      } finally {
        blocker.rollback();
      }
    }
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM access_log_imports latest "
                        + "JOIN access_log_imports prior ON prior.id = latest.supersedes_import_id "
                        + "WHERE latest.status = 'active' AND prior.status = 'superseded'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertEmployeeEntryTime("2099-06-18T03:00:00Z");
  }

  @Test
  void countsBrowserOnlyCardsOncePerIdentifierWhenAbsentFromTheLocalRoster() throws Exception {
    String csv =
        PERIOD
            + "\r\n通行日時,通行内容,個人番号\r\n"
            + "2099/06/18 09:00,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/18 09:05,入室,DEMO-CARD-QUALITY-1\r\n"
            + "2099/06/19 09:06,入室,DEMO-CARD-QUALITY-1\r\n"
            + "2099/06/19 09:07,入室,DEMO-CARD-QUALITY-2\r\n";
    var result = sendCsv(IMPORTS, ADMIN, csv.getBytes(StandardCharsets.UTF_8));

    assertThat(result.statusCode()).isEqualTo(200);
    assertThat(body(result).path("importedEntryCount").intValue()).isEqualTo(1);
    assertThat(body(result).path("unresolvedCardCount").intValue()).isEqualTo(2);
    assertThat(result.body()).doesNotContain("DEMO-CARD");
    assertEmployeeEntryTime("2099-06-18T00:00:00Z");
  }

  @Test
  void rejectsInvalidPeriodTimeWithoutReplacingAnActiveImport() throws Exception {
    var initial = sendCsv(IMPORTS, ADMIN, primaryCsv());
    assertThat(initial.statusCode()).isEqualTo(200);
    String invalid = new String(replacementCsv(), StandardCharsets.UTF_8).replace("23:59", "23:60");

    var result = sendCsv(IMPORTS, ADMIN, invalid.getBytes(StandardCharsets.UTF_8));

    assertProblem(result, 422, "invalid_access_log_csv");
    var history = body(send(IMPORTS, ADMIN, null));
    assertThat(history.size()).isEqualTo(1);
    assertThat(history.get(0)).isEqualTo(body(initial));
    assertEmployeeEntryTime("2099-06-17T15:05:00Z");
  }

  @Test
  void samePeriodImportReplacesAtomicallyAndFailedReplacementKeepsPriorImport() throws Exception {
    var first = sendCsv(IMPORTS, ADMIN, primaryCsv());
    assertThat(first.statusCode()).isEqualTo(200);
    var firstId = body(first).path("id").stringValue();
    assertEmployeeEntryTime("2099-06-17T15:05:00Z");

    var malformed = sendCsv(IMPORTS, ADMIN, "不正な入力".getBytes(StandardCharsets.UTF_8));
    assertProblem(malformed, 422, "invalid_access_log_csv");
    assertThat(malformed.body()).doesNotContain("UNKNOWN-DEMO-CARD");

    var historyAfterFailure = body(send(IMPORTS, ADMIN, null));
    assertThat(historyAfterFailure.size()).isEqualTo(1);
    assertThat(historyAfterFailure.get(0).path("id").stringValue()).isEqualTo(firstId);
    assertThat(historyAfterFailure.get(0).path("status").stringValue()).isEqualTo("active");
    assertEmployeeEntryTime("2099-06-17T15:05:00Z");

    jdbc.sql(
            "CREATE FUNCTION fail_access_log_entry_insert() RETURNS trigger LANGUAGE plpgsql "
                + "AS $$ BEGIN RAISE EXCEPTION 'simulated storage failure'; END $$")
        .update();
    jdbc.sql(
            "CREATE TRIGGER fail_access_log_entry_insert BEFORE INSERT ON access_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION fail_access_log_entry_insert()")
        .update();
    try {
      var failedWrite = sendCsv(IMPORTS, ADMIN, replacementCsv());
      assertProblem(failedWrite, 500, "storage_error");
      assertThat(failedWrite.body()).doesNotContain("DEMO-CARD");
    } finally {
      jdbc.sql("DROP TRIGGER fail_access_log_entry_insert ON access_log_entries").update();
      jdbc.sql("DROP FUNCTION fail_access_log_entry_insert()").update();
    }
    var activeAfterDbFailure = body(send(IMPORTS, ADMIN, null));
    assertThat(activeAfterDbFailure.size()).isEqualTo(1);
    assertThat(activeAfterDbFailure.get(0).path("id").stringValue()).isEqualTo(firstId);
    assertThat(activeAfterDbFailure.get(0).path("status").stringValue()).isEqualTo("active");
    assertEmployeeEntryTime("2099-06-17T15:05:00Z");

    var replacement = sendCsv(IMPORTS, ADMIN, replacementCsv());
    assertThat(replacement.statusCode()).isEqualTo(200);
    assertThat(body(send(IMPORTS, ADMIN, null)).size()).isEqualTo(2);
    assertEmployeeEntryTime("2099-06-18T03:00:00Z");
    assertThat(
            jdbc.sql("SELECT count(*) FROM access_log_imports WHERE status = 'active'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM access_log_imports WHERE status = 'superseded'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM access_log_entries WHERE first_entry_at = '2099-06-18 00:05:00+09'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  private void assertEmployeeEntryTime(String expected) throws Exception {
    var response = send(RECONCILIATION + "?from=2099-06-18&to=2099-06-18", MANAGER, null);
    assertThat(response.statusCode()).isEqualTo(200);
    var rows = body(response).path("rows");
    var employeeA = new java.util.ArrayList<tools.jackson.databind.JsonNode>();
    rows.forEach(
        row -> {
          if ("社員A".equals(row.path("displayName").stringValue())) employeeA.add(row);
        });
    assertThat(employeeA).hasSize(1);
    assertThat(employeeA.getFirst().path("firstEntryAt").stringValue()).isEqualTo(expected);
  }

  @Test
  void validatesDateRangesAndDoesNotReturnUnresolvedInformationToScopedViewers() throws Exception {
    sendCsv(IMPORTS, ADMIN, primaryCsv());
    assertProblem(
        send(RECONCILIATION + "?from=2099-06-12&to=2099-06-11", MANAGER, null),
        400,
        "invalid_access_log_range");
    assertProblem(
        send(RECONCILIATION + "?from=2099-05-01&to=2099-07-02", MANAGER, null),
        400,
        "invalid_access_log_range");
    assertThat(send(RECONCILIATION + "?from=2099-05-01&to=2099-07-01", MANAGER, null).statusCode())
        .isEqualTo(200);
    var result = send(RECONCILIATION + "?from=2099-06-11&to=2099-06-20", MANAGER, null);
    assertThat(result.statusCode()).isEqualTo(200);
    assertThat(result.body()).doesNotContain("DEMO-CARD", "unresolvedCardCount", "unresolvedCards");
  }

  private void addCheckIn(String employeeId, String date, String checkedAt) {
    jdbc.sql(
            "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                + "VALUES (:employeeId, :date, :checkedAt)")
        .param("employeeId", java.util.UUID.fromString(employeeId))
        .param("date", LocalDate.parse(date))
        .param("checkedAt", OffsetDateTime.parse(checkedAt))
        .update();
  }

  private static byte[] primaryCsv() {
    return (PERIOD
            + "\r\n通行日時,通行内容,個人番号\r\n"
            + "2099/06/18 00:05,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/18 00:10,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/18 08:59,入室,DEMO-CARD-A-2\r\n"
            + "2099/06/18 08:30,入室,DEMO-CARD-C-1\r\n"
            + "2099/06/18 10:01,入室,DEMO-CARD-D-1\r\n"
            + "2099/06/18 07:50,入室,DEMO-CARD-B-1\r\n"
            + "2099/06/18 11:00,退室,DEMO-CARD-MANAGER-1\r\n"
            + "2099/06/18 07:30,入室,UNKNOWN-DEMO-CARD\r\n"
            + "2099/06/19 10:00,入室,DEMO-CARD-C-1\r\n"
            + "2099/06/17 08:00,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/20 08:00,入室,DEMO-CARD-C-1\r\n")
        .getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] replacementCsv() {
    return (PERIOD + "\r\n通行日時,通行内容,個人番号\r\n2099/06/18 12:00,入室,DEMO-CARD-A-1\r\n")
        .getBytes(StandardCharsets.UTF_8);
  }

  private static void assertStatus(
      tools.jackson.databind.JsonNode rows, String name, String date, String status) {
    var matches = new java.util.ArrayList<tools.jackson.databind.JsonNode>();
    rows.forEach(
        row -> {
          if (name.equals(row.path("displayName").stringValue())
              && date.equals(row.path("date").stringValue())) matches.add(row);
        });
    assertThat(matches).hasSize(1);
    assertThat(matches.getFirst().path("status").stringValue()).isEqualTo(status);
  }
}
