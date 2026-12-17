package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class EventQrApiIT extends PostgresApiTestSupport {
  private static final String RECEIPT = "/api/v1/me/event-attendances";
  private static final String FIRST = "2026-12-05T15:00:00Z";
  private static final String ENDED = "2026-12-07T15:00:00Z";
  private static final String UPDATE_LOCK = "SELECT o.id%FOR NO KEY UPDATE OF o%";
  private static final String RECEIPT_LOCK = "SELECT o.id%FOR SHARE OF o%";
  private static final String INSERT_RECEIPT = "INSERT INTO event_attendances%";

  @Test
  void onlyActiveAdministratorsCanReadOrChangeQrAndGetHasNoSideEffects() throws Exception {
    var id = createOccurrence();
    String path = path(id);
    assertUnauthorized(send(path, null, null));
    assertUnauthorized(send(path, null, null, "POST"));
    assertProblem(
        send(path(UUID.randomUUID().toString()), ADMIN, null), 404, "event_occurrence_not_found");
    var initial = status(id, ADMIN);
    assertThat(initial.path("current").isNull()).isTrue();
    assertThat(initial.path("canModify").booleanValue()).isTrue();
    assertThat(status(id, SCOPED_ADMIN)).isEqualTo(initial);
    assertThat(count("event_qrs")).isZero();
    assertThat(count("event_qr_audit")).isZero();
    for (String actor : List.of(EMPLOYEE_A, MANAGER)) {
      assertProblem(send(path, actor, null), 403, "access_denied");
      assertProblem(send(path + "/audit", actor, null), 403, "access_denied");
      assertProblem(send(path, actor, null, "POST"), 403, "access_denied");
      assertProblem(send(path + "/rotate", actor, revision("1")), 403, "access_denied");
    }
    jdbc.sql("UPDATE employees SET active = false WHERE id = :id")
        .param("id", UUID.fromString(SCOPED_ADMIN_ID))
        .update();
    assertProblem(send(path, SCOPED_ADMIN, null), 403, "access_denied");
    assertProblem(send(path, SCOPED_ADMIN, null, "POST"), 403, "access_denied");
    assertThat(count("event_qrs")).isZero();
    assertThat(audit(id).size()).isEqualTo(5);
    assertThat(audit(id).get(0).path("actorId").stringValue()).isEqualTo(SCOPED_ADMIN_ID);
    assertThat(audit(id).get(0).path("outcome").stringValue()).isEqualTo("denied");
  }

  @Test
  void issueAndRotateAreAvailableBeforeAndDuringButAfterwardOnlyStatusIsAvailable()
      throws Exception {
    var id = createOccurrence();
    var unissued = createOccurrence();
    clock.set("2026-12-05T14:59:59Z");
    String first = issue(id);
    var upcoming = status(id, SCOPED_ADMIN);
    assertThat(token(upcoming)).isEqualTo(first);
    assertThat(upcoming.required("canCheckIn").booleanValue()).isFalse();
    assertThat(audit(id).size()).isEqualTo(1);
    assertProblem(send(path(id), ADMIN, null, "POST"), 409, "qr_state_changed");
    assertProblem(
        send(path(id) + "/rotate", ADMIN, "{\"expectedRevision\":1}"), 400, "invalid_request");
    clock.set("2026-12-07T14:59:59.999999Z");
    var updated = send(path(id) + "/rotate", SCOPED_ADMIN, revision("1"));
    assertThat(updated.statusCode()).isEqualTo(200);
    assertThat(body(updated).required("canCheckIn").booleanValue()).isTrue();
    String next = token(body(updated));
    assertThat(next).isNotEqualTo(first);
    assertProblem(send(path(id) + "/rotate", ADMIN, revision("1")), 409, "qr_state_changed");

    clock.set(ENDED);
    var ended = status(id, ADMIN);
    assertThat(ended.path("canModify").booleanValue()).isFalse();
    assertThat(ended.required("canCheckIn").booleanValue()).isFalse();
    assertThat(token(ended)).isEqualTo(next);
    assertThat(status(unissued, ADMIN).path("current").isNull()).isTrue();
    assertProblem(send(path(id) + "/rotate", ADMIN, revision("2")), 409, "event_qr_ended");
    assertProblem(send(path(unissued), ADMIN, null, "POST"), 409, "event_qr_ended");
    assertThat(count("event_qrs")).isEqualTo(1);
    var records = audit(id);
    assertThat(records.size()).isEqualTo(5);
    assertThat(records.get(2).path("actorId").stringValue()).isEqualTo(SCOPED_ADMIN_ID);
    assertThat(records.get(2).path("action").stringValue()).isEqualTo("rotate");
    assertThat(records.get(2).path("outcome").stringValue()).isEqualTo("changed");
    assertThat(records.get(2).path("revision").stringValue()).isEqualTo("2");
    assertThat(records.get(2).path("occurredAt").stringValue()).isNotBlank();
    assertThat(records.toString()).doesNotContain(first, next, "token", "nonce");
  }

  @Test
  void exactOccurrenceAndPurposeAreCheckedBeforeInclusiveJstDatesAndIdempotency() throws Exception {
    var id = createOccurrence();
    var another = createOccurrence();
    String event = issue(id);
    String other = issue(another);
    String office = issueQrToken();

    assertUnauthorized(send(RECEIPT, null, receipt(id, event)));
    assertProblem(receive("invalid-id", EMPLOYEE_A, event), 400, "invalid_qr_format");
    assertProblem(receive(id, EMPLOYEE_A, "x"), 400, "invalid_qr_format");
    assertProblem(receive(another, EMPLOYEE_A, event), 410, "invalid_qr");
    assertProblem(receive(id, EMPLOYEE_A, office), 410, "invalid_qr");
    assertProblem(send(BASE, EMPLOYEE_A, qrBody(event)), 410, "invalid_qr");

    clock.set("2026-12-05T14:59:59.999999Z");
    assertProblem(receive(id, EMPLOYEE_A, event), 409, "event_unavailable");
    clock.set(FIRST);
    var first = receive(id, EMPLOYEE_A, event);
    assertThat(first.statusCode()).isEqualTo(201);
    assertThat(body(first).path("occurrenceId").stringValue()).isEqualTo(id);
    assertThat(body(first).path("attendanceDate").stringValue()).isEqualTo("2026-12-06");
    assertThat(body(first).path("recordedAt").stringValue()).isEqualTo(FIRST);
    clock.set("2026-12-06T14:59:59.999999Z");
    var replay = receive(id, EMPLOYEE_A, event);
    assertThat(replay.statusCode()).isEqualTo(200);
    assertThat(body(replay)).isEqualTo(body(first));
    assertThat(receive(id, EMPLOYEE_B, event).statusCode()).isEqualTo(201);

    var rotated = send(path(id) + "/rotate", ADMIN, revision("1"));
    assertThat(rotated.statusCode()).isEqualTo(200);
    assertProblem(receive(id, EMPLOYEE_A, event), 410, "invalid_qr");
    assertThat(body(receive(id, EMPLOYEE_A, token(body(rotated))))).isEqualTo(body(first));
    assertThat(receive(another, EMPLOYEE_A, other).statusCode()).isEqualTo(201);

    clock.set("2026-12-07T14:59:59.999999Z");
    var last = receive(id, EMPLOYEE_A, token(body(rotated)));
    assertThat(last.statusCode()).isEqualTo(201);
    assertThat(body(last).path("attendanceDate").stringValue()).isEqualTo("2026-12-07");
    clock.set(ENDED);
    assertProblem(receive(id, EMPLOYEE_A, token(body(rotated))), 409, "event_unavailable");
    assertProblem(receive(id, EMPLOYEE_A, event), 410, "invalid_qr");
    assertThat(count("event_attendances")).isEqualTo(4);
    assertThat(count("attendance_check_ins")).isZero();
    assertThat(send(BASE, EMPLOYEE_A, qrBody(office)).statusCode()).isEqualTo(201);
    assertThat(count("event_attendances")).isEqualTo(4);
  }

  @Test
  void concurrentIssueRotateAndSameDayReceiptKeepOneCurrentQrAndOneReceipt() throws Exception {
    var id = createOccurrence();
    assertConcurrentChange(id, path(id), null, 201);
    assertConcurrentChange(id, path(id) + "/rotate", revision("1"), 200);
    assertThat(count("event_qrs")).isEqualTo(1);
    var status = status(id, ADMIN);
    assertThat(status.path("current").path("revision").stringValue()).isEqualTo("2");
    assertThat(audit(id).size()).isEqualTo(4);
    String token = token(status);
    clock.set(FIRST);
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, "LOCK TABLE event_attendances IN SHARE MODE");
      var a = pool.submit(() -> receive(id, EMPLOYEE_A, token));
      var b = pool.submit(() -> receive(id, EMPLOYEE_A, token));
      try {
        awaitWaitingStatements(observer, INSERT_RECEIPT);
      } finally {
        blocker.commit();
      }
      var first = a.get(10, TimeUnit.SECONDS);
      var second = b.get(10, TimeUnit.SECONDS);
      assertThat(List.of(first.statusCode(), second.statusCode()))
          .containsExactlyInAnyOrder(201, 200);
      assertThat(body(first)).isEqualTo(body(second));
    }
    assertThat(count("event_attendances")).isEqualTo(1);
  }

  @Test
  void rotationHoldingTheOccurrenceFirstRejectsWaitingReceiptWithOldQr() throws Exception {
    var id = createOccurrence();
    String first = issue(id);
    clock.set(FIRST);
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, "LOCK TABLE event_qr_audit IN SHARE MODE");
      var rotation = pool.submit(() -> send(path(id) + "/rotate", ADMIN, revision("1")));
      HttpResponse<String> receipt;
      try {
        awaitWaitingStatements(observer, "INSERT INTO event_qr_audit%", 1);
        var waiting = pool.submit(() -> receive(id, EMPLOYEE_A, first));
        awaitWaitingStatements(observer, RECEIPT_LOCK, 1);
        blocker.commit();
        receipt = waiting.get(10, TimeUnit.SECONDS);
      } finally {
        blocker.rollback();
      }
      assertThat(rotation.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
      assertProblem(receipt, 410, "invalid_qr");
      assertThat(count("event_attendances")).isZero();
    }
  }

  @Test
  void receiptHoldingTheOccurrenceFirstCommitsBeforeRotationCanInvalidateQr() throws Exception {
    var id = createOccurrence();
    String first = issue(id);
    clock.set(FIRST);
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, "LOCK TABLE event_attendances IN SHARE MODE");
      var receipt = pool.submit(() -> receive(id, EMPLOYEE_A, first));
      HttpResponse<String> rotation;
      try {
        awaitWaitingStatements(observer, INSERT_RECEIPT, 1);
        var waiting = pool.submit(() -> send(path(id) + "/rotate", ADMIN, revision("1")));
        awaitWaitingStatements(observer, UPDATE_LOCK, 1);
        blocker.commit();
        rotation = waiting.get(10, TimeUnit.SECONDS);
      } finally {
        blocker.rollback();
      }
      assertThat(rotation.statusCode()).isEqualTo(200);
      var created = receipt.get(10, TimeUnit.SECONDS);
      assertThat(created.statusCode()).isEqualTo(201);
      assertProblem(receive(id, EMPLOYEE_A, first), 410, "invalid_qr");
      var replay = receive(id, EMPLOYEE_A, token(body(rotation)));
      assertThat(replay.statusCode()).isEqualTo(200);
      assertThat(body(replay)).isEqualTo(body(created));
    }
  }

  @Test
  void failedAuditRollsBackRotation() throws Exception {
    var id = createOccurrence();
    String first = issue(id);
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "ALTER TABLE event_qr_audit ADD CONSTRAINT reject_event_rotation CHECK (action <> 'rotate') NOT VALID");
      try {
        assertProblem(send(path(id) + "/rotate", ADMIN, revision("1")), 500, "storage_error");
      } finally {
        statement.executeUpdate("ALTER TABLE event_qr_audit DROP CONSTRAINT reject_event_rotation");
      }
    }
    assertThat(token(status(id, ADMIN))).isEqualTo(first);
    assertThat(audit(id).size()).isEqualTo(1);
  }

  private void assertConcurrentChange(String id, String url, String payload, int success)
      throws Exception {
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(
          blocker,
          "SELECT id FROM event_occurrences WHERE id = '"
              + UUID.fromString(id)
              + "' FOR NO KEY UPDATE");
      var a = pool.submit(() -> send(url, ADMIN, payload, "POST"));
      var b = pool.submit(() -> send(url, SCOPED_ADMIN, payload, "POST"));
      try {
        awaitWaitingStatements(observer, UPDATE_LOCK);
      } finally {
        blocker.commit();
      }
      assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
          .extracting(HttpResponse::statusCode)
          .containsExactlyInAnyOrder(success, 409);
    }
  }

  private static void lock(Connection connection, String sql) throws Exception {
    connection.setAutoCommit(false);
    try (var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private String createOccurrence() throws Exception {
    var created =
        send(
            "/api/v1/admin/events",
            ADMIN,
            """
        {"name":"月例勉強会","startDate":"2026-12-06","endDate":"2026-12-07"}
        """);
    assertThat(created.statusCode()).isEqualTo(201);
    return body(created).path("occurrences").get(0).path("id").stringValue();
  }

  private String issue(String id) throws Exception {
    var issued = send(path(id), ADMIN, null, "POST");
    assertThat(issued.statusCode()).isEqualTo(201);
    return token(body(issued));
  }

  private JsonNode status(String id, String actor) throws Exception {
    var result = send(path(id), actor, null);
    assertThat(result.statusCode()).isEqualTo(200);
    return body(result);
  }

  private JsonNode audit(String id) throws Exception {
    var result = send(path(id) + "/audit", ADMIN, null);
    assertThat(result.statusCode()).isEqualTo(200);
    return body(result).path("entries");
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  private HttpResponse<String> receive(String id, String actor, String token) throws Exception {
    return send(RECEIPT, actor, receipt(id, token));
  }

  private static String path(String id) {
    return "/api/v1/admin/event-occurrences/" + id + "/qr";
  }

  private static String receipt(String id, String token) {
    return "{\"occurrenceId\":\"" + id + "\",\"qrToken\":\"" + token + "\"}";
  }

  private static String revision(String value) {
    return "{\"expectedRevision\":\"" + value + "\"}";
  }

  private static String token(JsonNode state) {
    return state.path("current").path("token").stringValue();
  }
}
