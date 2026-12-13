package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class EventVisibilityApiIT extends PostgresApiTestSupport {
  private static final String EVENTS = "/api/v1/admin/events";
  private static final String OCCURRENCES = "/api/v1/admin/event-occurrences/";
  private static final String HIDDEN = OCCURRENCES + "hidden";
  private static final String READ = "/api/v1/event-attendance";
  private static final String START = "2026-12-05T15:00:00Z";
  private static final String AUDIT_INSERT = "INSERT INTO event_occurrence_visibility_audit%";

  @Test
  void activeAdministratorsCanHideAndRestoreAtEachStageWithoutChangingDates() throws Exception {
    var event = series();
    var id = firstId(event);
    assertUnauthorized(send(HIDDEN, null, null));
    assertUnauthorized(change(id, "hide", null));
    assertUnauthorized(change(id, "restore", null));
    for (var employee : List.of(MANAGER, ORGANIZER, COMBINED, EMPLOYEE_A)) {
      assertProblem(send(HIDDEN, employee, null), 403, "access_denied");
      assertProblem(change(id, "hide", employee), 403, "access_denied");
      assertProblem(change(id, "restore", employee), 403, "access_denied");
    }
    assertProblem(
        change(UUID.randomUUID().toString(), "hide", ADMIN), 404, "event_occurrence_not_found");

    var instants = List.of("2026-12-05T14:59:59Z", START, "2026-12-07T15:00:00Z");
    var stages = List.of("upcoming", "in_progress", "ended");
    for (int i = 0; i < stages.size(); i++) {
      clock.set(instants.get(i));
      assertChanged(change(id, "hide", ADMIN), true);
      assertChanged(change(id, "hide", ADMIN), false);
      assertThat(visible(event).size()).isZero();
      var entry = body(send(HIDDEN, SCOPED_ADMIN, null)).path("occurrences").get(0);
      assertThat(entry.path("id").stringValue()).isEqualTo(id);
      assertThat(entry.path("occurrenceNumber").intValue()).isEqualTo(1);
      assertThat(entry.path("hiddenAt").stringValue()).isNotBlank();
      assertChanged(change(id, "restore", SCOPED_ADMIN), true);
      assertChanged(change(id, "restore", SCOPED_ADMIN), false);
      var restored = visible(event).get(0);
      assertThat(restored.path("id").stringValue()).isEqualTo(id);
      assertThat(restored.path("startDate").stringValue()).isEqualTo("2026-12-06");
      assertThat(restored.path("endDate").stringValue()).isEqualTo("2026-12-07");
      assertThat(restored.path("state").stringValue()).isEqualTo(stages.get(i));
    }
    assertProblem(send(qr(id), ADMIN, null, "POST"), 409, "event_qr_ended");
    assertThat(
            jdbc.sql(
                    """
        SELECT action || ':' || actor_id FROM event_occurrence_visibility_audit ORDER BY id
        """)
                .query(String.class)
                .list())
        .containsExactly(
            "hide:" + ADMIN_ID, "restore:" + SCOPED_ADMIN_ID,
            "hide:" + ADMIN_ID, "restore:" + SCOPED_ADMIN_ID,
            "hide:" + ADMIN_ID, "restore:" + SCOPED_ADMIN_ID);
    jdbc.sql("UPDATE employees SET active = false WHERE id = :id")
        .param("id", UUID.fromString(SCOPED_ADMIN_ID))
        .update();
    assertProblem(send(HIDDEN, SCOPED_ADMIN, null), 403, "access_denied");
    assertProblem(change(id, "hide", SCOPED_ADMIN), 403, "access_denied");
  }

  @Test
  void newQrRetainsTheFirstReceiptAndSeriesCsvKeepsHiddenRowsAndTheirNumbers() throws Exception {
    clock.set(START);
    var event = series();
    var seriesId = event.path("id").stringValue();
    var second = add(seriesId, "隠す回");
    var third = add(seriesId, "次の回");
    var old = issue(second);
    var otherQr = issue(third);
    var officeQr = issueQrToken();
    var receipt = receive(second, old);
    assertThat(receipt.statusCode()).isEqualTo(201);
    var report = READ + "/series/" + seriesId + "/export";
    String before = send(report, ORGANIZER, null).body();

    assertChanged(change(second, "hide", ADMIN), true);
    assertThat(visible(event).findValues("occurrenceNumber"))
        .extracting(JsonNode::intValue)
        .containsExactlyInAnyOrder(1, 3);
    assertThat(body(send(READ + "/series", ORGANIZER, null)).toString()).doesNotContain(second);
    assertThat(body(send("/api/v1/team-attendance", MANAGER, null)).toString())
        .doesNotContain(second);
    assertProblem(
        send(READ + "/occurrences/" + second + "?date=2026-12-06", ORGANIZER, null),
        404,
        "event_occurrence_not_found");
    assertProblem(
        send(READ + "/occurrences/" + second + "/export?date=2026-12-06", ORGANIZER, null),
        404,
        "event_occurrence_not_found");
    assertThat(send(report, ORGANIZER, null).body())
        .isEqualTo(before)
        .contains(",2,隠す回,2026-12-06,出席,社員A,", ",3,次の回,");
    assertProblem(send(report, ADMIN, null), 403, "access_denied");
    assertProblem(send(report, MANAGER, null), 403, "access_denied");
    assertProblem(send(qr(second), ADMIN, null), 409, "event_occurrence_hidden");
    assertProblem(send(qr(second), ADMIN, null, "POST"), 409, "event_occurrence_hidden");
    assertProblem(rotate(second), 409, "event_occurrence_hidden");
    assertProblem(receive(second, old), 410, "invalid_qr");
    assertThat(receive(third, otherQr).statusCode()).isEqualTo(201);
    assertThat(send(BASE, EMPLOYEE_A, qrBody(officeQr)).statusCode()).isEqualTo(201);

    assertChanged(change(second, "restore", ADMIN), true);
    assertThat(visible(event).findValues("occurrenceNumber"))
        .extracting(JsonNode::intValue)
        .containsExactlyInAnyOrder(1, 2, 3);
    assertThat(body(send(qr(second), ADMIN, null)).path("current").isNull()).isTrue();
    assertProblem(receive(second, old), 410, "invalid_qr");
    assertProblem(rotate(second), 409, "qr_state_changed");
    clock.set("2026-12-05T15:05:00Z");
    var issued = send(qr(second), ADMIN, null, "POST");
    assertThat(issued.statusCode()).isEqualTo(201);
    assertThat(body(issued).path("current").path("revision").stringValue()).isEqualTo("2");
    var replay = receive(second, token(issued));
    assertThat(replay.statusCode()).isEqualTo(200);
    assertThat(body(replay)).isEqualTo(body(receipt));
    assertProblem(rotate(second), 409, "qr_state_changed");
    assertProblem(receive(second, old), 410, "invalid_qr");
  }

  @Test
  void whenHideCommitsFirstTheWaitingReceiptCannotWrite() throws Exception {
    clock.set(START);
    var id = firstId(series());
    var qr = issue(id);
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, "LOCK TABLE event_occurrence_visibility_audit IN SHARE MODE");
      var hide = pool.submit(() -> change(id, "hide", ADMIN));
      HttpResponse<String> receipt;
      try {
        awaitWaitingStatements(observer, AUDIT_INSERT, 1);
        var waiting = pool.submit(() -> receive(id, qr));
        awaitWaitingStatements(observer, "SELECT o.id%FOR SHARE OF o%", 1);
        blocker.commit();
        receipt = waiting.get(10, TimeUnit.SECONDS);
      } finally {
        blocker.rollback();
      }
      assertChanged(hide.get(10, TimeUnit.SECONDS), true);
      assertProblem(receipt, 410, "invalid_qr");
      assertThat(jdbc.sql("SELECT count(*) FROM event_attendances").query(Long.class).single())
          .isZero();
    }
  }

  @Test
  void whenReceiptCommitsFirstHideRetainsIt() throws Exception {
    clock.set(START);
    var id = firstId(series());
    var qr = issue(id);
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, "LOCK TABLE event_attendances IN SHARE MODE");
      var receipt = pool.submit(() -> receive(id, qr));
      HttpResponse<String> hide;
      try {
        awaitWaitingStatements(observer, "INSERT INTO event_attendances%", 1);
        var waiting = pool.submit(() -> change(id, "hide", ADMIN));
        awaitWaitingStatements(observer, "SELECT o.id%FOR NO KEY UPDATE OF o%", 1);
        blocker.commit();
        hide = waiting.get(10, TimeUnit.SECONDS);
      } finally {
        blocker.rollback();
      }
      assertChanged(hide, true);
      var first = receipt.get(10, TimeUnit.SECONDS);
      assertThat(first.statusCode()).isEqualTo(201);
      assertProblem(receive(id, qr), 410, "invalid_qr");
      assertChanged(change(id, "restore", ADMIN), true);
      var replay = receive(id, issue(id));
      assertThat(replay.statusCode()).isEqualTo(200);
      assertThat(body(replay)).isEqualTo(body(first));
    }
  }

  @Test
  void auditFailureRollsBackVisibilityAndQrRevocation() throws Exception {
    clock.set(START);
    var event = series();
    var id = firstId(event);
    var old = issue(id);
    rejectAudit(id, "hide");
    assertThat(visible(event).size()).isEqualTo(1);
    assertThat(token(send(qr(id), ADMIN, null))).isEqualTo(old);
    assertThat(receive(id, old).statusCode()).isEqualTo(201);
    assertChanged(change(id, "hide", ADMIN), true);
    rejectAudit(id, "restore");
    assertThat(visible(event).size()).isZero();
    assertProblem(receive(id, old), 410, "invalid_qr");
    assertThat(
            jdbc.sql("SELECT action FROM event_occurrence_visibility_audit")
                .query(String.class)
                .list())
        .containsExactly("hide");
  }

  private void rejectAudit(String id, String action) throws Exception {
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "ALTER TABLE event_occurrence_visibility_audit ADD CONSTRAINT reject_visibility CHECK (action <> '"
              + action
              + "') NOT VALID");
      try {
        assertProblem(change(id, action, ADMIN), 500, "storage_error");
      } finally {
        statement.executeUpdate(
            "ALTER TABLE event_occurrence_visibility_audit DROP CONSTRAINT reject_visibility");
      }
    }
  }

  private JsonNode series() throws Exception {
    var result =
        send(
            EVENTS,
            ADMIN,
            "{\"name\":\"月例勉強会\",\"startDate\":\"2026-12-06\",\"endDate\":\"2026-12-07\"}");
    assertThat(result.statusCode()).isEqualTo(201);
    return body(result);
  }

  private String add(String series, String name) throws Exception {
    var result =
        send(
            "/api/v1/admin/event-series/" + series + "/events",
            ADMIN,
            "{\"name\":\"" + name + "\",\"startDate\":\"2026-12-06\"}");
    assertThat(result.statusCode()).isEqualTo(201);
    return body(result).path("id").stringValue();
  }

  private JsonNode visible(JsonNode expected) throws Exception {
    var rows = body(send(EVENTS, ADMIN, null)).path("series");
    return StreamSupport.stream(rows.spliterator(), false)
        .filter(series -> series.path("id").equals(expected.path("id")))
        .findFirst()
        .orElseThrow()
        .path("occurrences");
  }

  private static String firstId(JsonNode series) {
    return series.path("occurrences").get(0).path("id").stringValue();
  }

  private static String qr(String id) {
    return OCCURRENCES + id + "/qr";
  }

  private String issue(String id) throws Exception {
    var result = send(qr(id), ADMIN, null, "POST");
    assertThat(result.statusCode()).isEqualTo(201);
    return token(result);
  }

  private static String token(HttpResponse<String> result) {
    return body(result).path("current").path("token").stringValue();
  }

  private HttpResponse<String> rotate(String id) throws Exception {
    return send(qr(id) + "/rotate", ADMIN, "{\"expectedRevision\":\"1\"}");
  }

  private HttpResponse<String> receive(String id, String token) throws Exception {
    return send(
        "/api/v1/me/event-attendances",
        EMPLOYEE_A,
        "{\"occurrenceId\":\"" + id + "\",\"qrToken\":\"" + token + "\"}");
  }

  private HttpResponse<String> change(String id, String action, String actor) throws Exception {
    return send(OCCURRENCES + id + "/" + action, actor, null, "POST");
  }

  private static void assertChanged(HttpResponse<String> result, boolean changed) {
    assertThat(result.statusCode()).isEqualTo(200);
    assertThat(body(result).path("changed").booleanValue()).isEqualTo(changed);
  }

  private static void lock(Connection connection, String sql) throws Exception {
    connection.setAutoCommit(false);
    try (var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }
}
