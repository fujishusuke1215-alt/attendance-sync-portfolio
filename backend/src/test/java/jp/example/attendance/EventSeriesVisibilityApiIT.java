package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class EventSeriesVisibilityApiIT extends PostgresApiTestSupport {
  private static final String ADMIN_EVENTS = "/api/v1/admin/events";
  private static final String SERIES = "/api/v1/admin/event-series/";
  private static final String OCCURRENCE = "/api/v1/admin/event-occurrences/";
  private static final String VIEW = "/api/v1/event-attendance";
  private static final String AUDIT_TABLE = "event_series_visibility_audit";
  private static final String SERIES_AUDIT_WRITE = "INSERT INTO " + AUDIT_TABLE + "%";
  private static final String SHARE_SERIES = "SELECT 1 FROM event_series%FOR SHARE%";
  private static final String LOCK_SERIES =
      "SELECT hidden_at IS NOT NULL FROM event_series%FOR NO KEY UPDATE%";
  private static final String TODAY_JST = "2026-12-06";
  private static final String START = "2026-12-05T15:00:00Z";

  @Test
  void onlyActiveAdministratorsCanManageSeriesAndSameStateRequestsDoNotAudit() throws Exception {
    var series = create("研修");
    String id = id(series);
    assertUnauthorized(send(SERIES + "hidden", null, null));
    assertUnauthorized(change(id, "hide", null));
    assertUnauthorized(change(id, "restore", null));
    for (var actor : List.of(MANAGER, ORGANIZER, COMBINED, EMPLOYEE_A)) {
      assertProblem(send(SERIES + "hidden", actor, null), 403, "access_denied");
      assertProblem(change(id, "hide", actor), 403, "access_denied");
      assertProblem(change(id, "restore", actor), 403, "access_denied");
    }
    assertProblem(
        change(UUID.randomUUID().toString(), "hide", ADMIN), 404, "event_series_not_found");
    assertThat(body(send(SERIES + "hidden", ADMIN, null)).path("series").size()).isZero();
    assertChanged(change(id, "hide", ADMIN), true);
    assertChanged(change(id, "hide", ADMIN), false);
    var hidden = body(send(SERIES + "hidden", SCOPED_ADMIN, null)).path("series").get(0);
    assertThat(id(hidden)).isEqualTo(id);
    assertThat(hidden.path("hiddenAt").stringValue()).isNotBlank();
    assertChanged(change(id, "restore", SCOPED_ADMIN), true);
    assertChanged(change(id, "restore", ADMIN), false);
    assertThat(
            jdbc.sql("SELECT action || ':' || actor_id FROM " + AUDIT_TABLE + " ORDER BY id")
                .query(String.class)
                .list())
        .containsExactly("hide:" + ADMIN_ID, "restore:" + SCOPED_ADMIN_ID);
    jdbc.sql("UPDATE employees SET active = false WHERE id = :id")
        .param("id", UUID.fromString(SCOPED_ADMIN_ID))
        .update();
    assertProblem(change(id, "hide", SCOPED_ADMIN), 403, "access_denied");
  }

  @Test
  void hideAndRestorePreserveIndividualHideAndRecordsAndOnlyAffectThisSeries() throws Exception {
    clock.set(START);
    var series = create("保存する研修");
    String seriesId = id(series);
    String first = first(series);
    String second = add(seriesId, "個別に非表示の回");
    String third = add(seriesId, "第3回の内容");
    String other = first(create("別シリーズ"));
    String initial = issue(first);
    String secondQr = issue(second);
    String thirdQr = issue(third);
    String otherQr = issue(other);
    String office = issueQrToken();
    var result = receive(first, initial);
    assertThat(result.statusCode()).isEqualTo(201);
    assertThat(receive(second, secondQr).statusCode()).isEqualTo(201);
    assertChanged(send(OCCURRENCE + second + "/hide", ADMIN, null, "POST"), true);
    String export = VIEW + "/series/" + seriesId + "/export";
    String before = send(export, ORGANIZER, null).body();
    assertThat(before)
        .contains(",1,保存する研修,2026-12-06,出席,社員A,", ",2,個別に非表示の回,2026-12-06,出席,社員A,", ",3,第3回の内容,");

    assertThat(body(send("/api/v1/team-attendance", COMBINED, null)).toString())
        .contains(first, third)
        .doesNotContain(second);
    assertChanged(change(seriesId, "hide", ADMIN), true);
    assertThat(body(send(ADMIN_EVENTS, ADMIN, null)).toString()).doesNotContain(seriesId);
    var catalog = body(send(VIEW + "/series", COMBINED, null));
    assertThat(catalog.path("series").toString()).doesNotContain(seriesId, first, second, third);
    assertThat(catalog.path("hiddenSeries").get(0).properties()).hasSize(2);
    assertThat(id(catalog.path("hiddenSeries").get(0))).isEqualTo(seriesId);
    assertThat(body(send("/api/v1/team-attendance", COMBINED, null)).toString())
        .doesNotContain(first, second, third);
    for (String oid : List.of(first, second, third)) {
      String view = VIEW + "/occurrences/" + oid;
      assertProblem(
          send(view + "?date=" + TODAY_JST, ORGANIZER, null), 404, "event_occurrence_not_found");
      assertProblem(
          send(view + "/export?date=" + TODAY_JST, ORGANIZER, null),
          404,
          "event_occurrence_not_found");
    }
    for (var actor : List.of(ORGANIZER, COMBINED)) {
      var csv = send(export, actor, null);
      assertThat(csv.statusCode()).isEqualTo(200);
      assertThat(csv.body()).isEqualTo(before).doesNotContain("別シリーズ");
    }
    for (var actor : List.of(ADMIN, MANAGER, EMPLOYEE_A)) {
      assertProblem(send(export, actor, null), 403, "access_denied");
    }
    assertProblem(send(qr(first), ADMIN, null), 409, "event_series_hidden");
    assertProblem(issueResponse(first), 409, "event_series_hidden");
    assertProblem(rotate(third), 409, "event_series_hidden");
    assertProblem(receive(first, initial), 410, "invalid_qr");
    assertProblem(receive(third, thirdQr), 410, "invalid_qr");
    assertThat(receive(other, otherQr).statusCode()).isEqualTo(201);
    assertThat(send(BASE, EMPLOYEE_A, qrBody(office)).statusCode()).isEqualTo(201);

    assertChanged(change(seriesId, "restore", ADMIN), true);
    var list = body(send(ADMIN_EVENTS, ADMIN, null)).path("series");
    var restored =
        list.findValues("occurrences").stream()
            .filter(occurrences -> occurrences.toString().contains(first))
            .findFirst()
            .orElseThrow();
    assertThat(restored.findValues("id"))
        .extracting(JsonNode::stringValue)
        .containsExactlyInAnyOrder(first, third);
    assertThat(restored.findValues("occurrenceNumber"))
        .extracting(JsonNode::intValue)
        .containsExactlyInAnyOrder(1, 3);
    assertThat(body(send(OCCURRENCE + "hidden", ADMIN, null)).path("occurrences").toString())
        .contains(second);
    assertThat(body(send(qr(first), ADMIN, null)).path("current").isNull()).isTrue();
    assertProblem(receive(first, initial), 410, "invalid_qr");
    assertProblem(receive(second, secondQr), 410, "invalid_qr");
    assertProblem(receive(third, thirdQr), 410, "invalid_qr");
    clock.set("2026-12-05T15:30:00Z");
    var newQr = issueResponse(first);
    assertThat(newQr.statusCode()).isEqualTo(201);
    assertThat(body(newQr).path("current").path("revision").stringValue()).isEqualTo("2");
    var replay = receive(first, token(newQr));
    assertThat(replay.statusCode()).isEqualTo(200);
    assertThat(body(replay)).isEqualTo(body(result));
    assertThat(send(export, COMBINED, null).body()).isEqualTo(before);
  }

  @Test
  void bothReceiptAndHideCommitOrdersRespectTheSeriesLock() throws Exception {
    clock.set(START);
    var hiddenFirst = create("先に非表示");
    String first = first(hiddenFirst);
    String firstQr = issue(first);
    var rejected =
        runInOrder(
            AUDIT_TABLE,
            SERIES_AUDIT_WRITE,
            SHARE_SERIES,
            () -> change(id(hiddenFirst), "hide", ADMIN),
            () -> receive(first, firstQr));
    assertChanged(rejected.get(0), true);
    assertProblem(rejected.get(1), 410, "invalid_qr");

    var receiptFirst = create("先に受付");
    String second = first(receiptFirst);
    String secondQr = issue(second);
    var accepted =
        runInOrder(
            "event_attendances",
            "INSERT INTO event_attendances%",
            LOCK_SERIES,
            () -> receive(second, secondQr),
            () -> change(id(receiptFirst), "hide", ADMIN));
    assertThat(accepted.get(0).statusCode()).isEqualTo(201);
    assertChanged(accepted.get(1), true);
    assertProblem(receive(second, secondQr), 410, "invalid_qr");
    assertThat(jdbc.sql("SELECT occurrence_id FROM event_attendances").query(UUID.class).list())
        .containsExactly(UUID.fromString(second));
  }

  @Test
  void hidingSerializesWithIssuanceAndRotationInBothOrders() throws Exception {
    clock.set(START);
    for (boolean rotate : List.of(false, true)) {
      var hiddenFirst = create("非表示が先");
      String first = first(hiddenFirst);
      if (rotate) issue(first);
      var rejected =
          runInOrder(
              AUDIT_TABLE,
              SERIES_AUDIT_WRITE,
              SHARE_SERIES,
              () -> change(id(hiddenFirst), "hide", ADMIN),
              () -> rotate ? rotate(first) : issueResponse(first));
      assertChanged(rejected.get(0), true);
      assertProblem(rejected.get(1), 409, "event_series_hidden");

      var qrFirst = create("QRが先");
      String second = first(qrFirst);
      if (rotate) issue(second);
      var accepted =
          runInOrder(
              "event_qr_audit",
              "INSERT INTO event_qr_audit%",
              LOCK_SERIES,
              () -> rotate ? rotate(second) : issueResponse(second),
              () -> change(id(qrFirst), "hide", ADMIN));
      assertThat(accepted.get(0).statusCode()).isEqualTo(rotate ? 200 : 201);
      assertChanged(accepted.get(1), true);
      assertProblem(receive(second, token(accepted.get(0))), 410, "invalid_qr");
    }
    assertThat(
            jdbc.sql("SELECT count(*) FROM event_qrs WHERE nonce IS NOT NULL")
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void auditFailureRollsBackSeriesVisibilityAndQrChanges() throws Exception {
    clock.set(START);
    var series = create("監査を検証する回");
    String id = id(series);
    String occurrence = first(series);
    String token = issue(occurrence);
    rejectAudit(id, "hide");
    assertThat(token(send(qr(occurrence), ADMIN, null))).isEqualTo(token);
    assertThat(receive(occurrence, token).statusCode()).isEqualTo(201);
    assertChanged(change(id, "hide", ADMIN), true);
    rejectAudit(id, "restore");
    assertThat(id(body(send(SERIES + "hidden", ADMIN, null)).path("series").get(0))).isEqualTo(id);
    assertProblem(receive(occurrence, token), 410, "invalid_qr");
    assertThat(jdbc.sql("SELECT action FROM " + AUDIT_TABLE).query(String.class).list())
        .containsExactly("hide");
  }

  @Test
  void restoringDoesNotMakeAnOldSeriesOrOccurrenceEditFormCurrentAgain() throws Exception {
    clock.set(START);
    var series = create("旧フォームの検証");
    String id = id(series);
    String oid = first(series);
    assertChanged(change(id, "hide", ADMIN), true);
    assertChanged(change(id, "restore", ADMIN), true);
    assertProblem(
        send(SERIES + id, ADMIN, "{\"name\":\"変更後\",\"expectedRevision\":\"0\"}", "PUT"),
        409,
        "event_edit_conflict");
    assertProblem(
        send(
            OCCURRENCE + oid,
            ADMIN,
            "{\"name\":\"変更後\",\"startDate\":\"2026-12-06\",\"endDate\":\"2026-12-06\",\"expectedRevision\":\"0\"}",
            "PUT"),
        409,
        "event_edit_conflict");
  }

  @Test
  void hiddenSeriesRejectsEachWriteUntilRestoredAndAnIndividuallyHiddenOccurrenceStillNeedsRestore()
      throws Exception {
    clock.set(START);
    var series = create("復元してから操作");
    String id = id(series);
    String first = first(series);
    String second = add(id, "個別に非表示");
    String oldQr = issue(second);
    assertChanged(changeOccurrence(second, "hide"), true);

    assertChanged(change(id, "hide", ADMIN), true);
    assertProblem(rename(id, "0"), 409, "event_series_hidden");
    assertProblem(
        send(SERIES + id + "/events", ADMIN, event("追加できない回")), 409, "event_series_hidden");
    assertProblem(edit(first, "0"), 409, "event_series_hidden");
    assertProblem(edit(second, "0"), 409, "event_series_hidden");
    assertProblem(changeOccurrence(first, "hide"), 409, "event_series_hidden");
    assertProblem(changeOccurrence(second, "restore"), 409, "event_series_hidden");
    assertThat(body(send(OCCURRENCE + "hidden", ADMIN, null)).path("occurrences").size()).isZero();
    assertThat(send(VIEW + "/series/" + id + "/export", ORGANIZER, null).statusCode())
        .isEqualTo(200);

    assertChanged(change(id, "restore", ADMIN), true);
    var list = body(send(ADMIN_EVENTS, ADMIN, null)).path("series").get(0);
    assertThat(list.path("name").stringValue()).isEqualTo("復元してから操作");
    assertThat(list.path("occurrences").size()).isEqualTo(1);
    assertThat(id(list.path("occurrences").get(0))).isEqualTo(first);
    var hidden = body(send(OCCURRENCE + "hidden", ADMIN, null)).path("occurrences");
    assertThat(hidden.findValues("id")).extracting(JsonNode::stringValue).containsExactly(second);
    assertThat(jdbc.sql("SELECT count(*) FROM event_edit_audit").query(Long.class).single())
        .isZero();
    assertThat(
            jdbc.sql("SELECT action FROM event_occurrence_visibility_audit")
                .query(String.class)
                .list())
        .containsExactly("hide");

    assertThat(rename(id, list.path("editRevision").stringValue()).statusCode()).isEqualTo(200);
    assertThat(
            edit(first, list.path("occurrences").get(0).path("editRevision").stringValue())
                .statusCode())
        .isEqualTo(200);
    var added = send(SERIES + id + "/events", ADMIN, event("復元後の追加"));
    assertThat(added.statusCode()).isEqualTo(201);
    assertThat(body(added).path("occurrenceNumber").intValue()).isEqualTo(3);
    assertChanged(changeOccurrence(first, "hide"), true);
    assertProblem(edit(second, "0"), 409, "event_occurrence_hidden");
    assertChanged(changeOccurrence(second, "restore"), true);
    assertProblem(receive(second, oldQr), 410, "invalid_qr");
    var rows = body(send(ADMIN_EVENTS, ADMIN, null)).path("series").get(0).path("occurrences");
    var restored =
        StreamSupport.stream(rows.spliterator(), false)
            .filter(occurrence -> second.equals(id(occurrence)))
            .findFirst()
            .orElseThrow();
    assertThat(edit(second, restored.path("editRevision").stringValue()).statusCode())
        .isEqualTo(200);
    assertChanged(changeOccurrence(first, "restore"), true);
  }

  @Test
  void writesWaitingOnTheSeriesLockRejectAfterHideCommits() throws Exception {
    clock.set(START);
    var adding = create("追加より先に非表示");
    String id = id(adding);
    var addRejected =
        runInOrder(
            AUDIT_TABLE,
            SERIES_AUDIT_WRITE,
            "SELECT name, edit_revision,%FOR NO KEY UPDATE%",
            () -> change(id, "hide", ADMIN),
            () -> send(SERIES + id + "/events", ADMIN, event("追加")));
    assertChanged(addRejected.getFirst(), true);
    assertProblem(addRejected.getLast(), 409, "event_series_hidden");

    var editing = create("編集より先に非表示");
    var editRejected =
        runInOrder(
            AUDIT_TABLE,
            SERIES_AUDIT_WRITE,
            SHARE_SERIES,
            () -> change(id(editing), "hide", ADMIN),
            () -> edit(first(editing), "0"));
    assertChanged(editRejected.getFirst(), true);
    assertProblem(editRejected.getLast(), 409, "event_series_hidden");
  }

  private HttpResponse<String> rename(String id, String revision) throws Exception {
    return send(
        SERIES + id,
        ADMIN,
        "{\"name\":\"新しいシリーズ名\",\"expectedRevision\":\"" + revision + "\"}",
        "PUT");
  }

  private HttpResponse<String> edit(String occurrence, String revision) throws Exception {
    return send(
        OCCURRENCE + occurrence,
        ADMIN,
        "{\"name\":\"新しい開催回名\",\"startDate\":\"2026-12-06\",\"endDate\":\"2026-12-06\",\"expectedRevision\":\""
            + revision
            + "\"}",
        "PUT");
  }

  private HttpResponse<String> changeOccurrence(String id, String action) throws Exception {
    return send(OCCURRENCE + id + "/" + action, ADMIN, null, "POST");
  }

  private List<HttpResponse<String>> runInOrder(
      String table,
      String firstSql,
      String secondSql,
      Callable<HttpResponse<String>> first,
      Callable<HttpResponse<String>> second)
      throws Exception {
    try (var pool = Executors.newFixedThreadPool(2);
        var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var statement = blocker.createStatement()) {
      blocker.setAutoCommit(false);
      statement.execute("LOCK TABLE " + table + " IN SHARE MODE");
      try {
        var head = pool.submit(first);
        awaitWaitingStatements(observer, firstSql, 1);
        var tail = pool.submit(second);
        awaitWaitingStatements(observer, secondSql, 1);
        blocker.commit();
        return List.of(head.get(10, TimeUnit.SECONDS), tail.get(10, TimeUnit.SECONDS));
      } finally {
        blocker.rollback();
      }
    }
  }

  private void rejectAudit(String id, String action) throws Exception {
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "ALTER TABLE "
              + AUDIT_TABLE
              + " ADD CONSTRAINT reject_series_visibility CHECK (action <> '"
              + action
              + "') NOT VALID");
      try {
        assertProblem(change(id, action, ADMIN), 500, "storage_error");
      } finally {
        statement.executeUpdate(
            "ALTER TABLE " + AUDIT_TABLE + " DROP CONSTRAINT reject_series_visibility");
      }
    }
  }

  private JsonNode create(String name) throws Exception {
    var response = send(ADMIN_EVENTS, ADMIN, event(name));
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response);
  }

  private String add(String series, String name) throws Exception {
    var response = send(SERIES + series + "/events", ADMIN, event(name));
    assertThat(response.statusCode()).isEqualTo(201);
    return id(body(response));
  }

  private static String event(String name) {
    return "{\"name\":\"" + name + "\",\"startDate\":\"" + TODAY_JST + "\"}";
  }

  private static String id(JsonNode row) {
    return row.path("id").stringValue();
  }

  private static String first(JsonNode series) {
    return id(series.path("occurrences").get(0));
  }

  private static String qr(String id) {
    return OCCURRENCE + id + "/qr";
  }

  private String issue(String id) throws Exception {
    var response = issueResponse(id);
    assertThat(response.statusCode()).isEqualTo(201);
    return token(response);
  }

  private HttpResponse<String> issueResponse(String id) throws Exception {
    return send(qr(id), ADMIN, null, "POST");
  }

  private HttpResponse<String> rotate(String id) throws Exception {
    return send(qr(id) + "/rotate", ADMIN, "{\"expectedRevision\":\"1\"}");
  }

  private static String token(HttpResponse<String> response) {
    return body(response).path("current").path("token").stringValue();
  }

  private HttpResponse<String> receive(String id, String token) throws Exception {
    return send(
        "/api/v1/me/event-attendances",
        EMPLOYEE_A,
        "{\"occurrenceId\":\"" + id + "\",\"qrToken\":\"" + token + "\"}");
  }

  private HttpResponse<String> change(String id, String action, String actor) throws Exception {
    return send(SERIES + id + "/" + action, actor, null, "POST");
  }

  private static void assertChanged(HttpResponse<String> response, boolean changed) {
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("changed").booleanValue()).isEqualTo(changed);
  }
}
