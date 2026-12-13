package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class EventEditApiIT extends PostgresApiTestSupport {
  private static final String EVENTS = "/api/v1/admin/events";
  private static final String SERIES = "/api/v1/admin/event-series/";
  private static final String OCCURRENCES = "/api/v1/admin/event-occurrences/";
  private static final String READ = "/api/v1/event-attendance/";
  private static final String BEFORE = "2026-12-05T14:59:59Z";
  private static final String START = "2026-12-05T15:00:00Z";
  private static final String NEXT_DAY = "2026-12-06T15:00:00Z";
  private static final String START_DATE = "2026-12-06";
  private static final String NEXT_DATE = "2026-12-07";
  private static final String EDIT_LOCK =
      "SELECT o.id, o.name, o.start_date%FOR NO KEY UPDATE OF o%";

  @Test
  void administratorEditsUpcomingDatesAndSeriesNameAndAuditsTheChangedFields() throws Exception {
    clock.set(BEFORE);
    var event = create(START_DATE, NEXT_DATE);
    var series = seriesId(event);
    var id = occurrenceId(event);
    var added =
        send(
            SERIES + series + "/events",
            ADMIN,
            "{\"name\":\"別の開催回\",\"startDate\":\"2026-12-06\"}");
    assertThat(added.statusCode()).isEqualTo(201);
    String edit = fields("新しい開催回", NEXT_DATE, "2026-12-08", "0");
    assertUnauthorized(update(OCCURRENCES + id, null, edit));
    assertUnauthorized(update(SERIES + series, null, name("改善講座", "0")));
    for (var actor : List.of(EMPLOYEE_A, ORGANIZER, MANAGER, COMBINED)) {
      assertProblem(update(OCCURRENCES + id, actor, edit), 403, "access_denied");
      assertProblem(update(SERIES + series, actor, name("改善講座", "0")), 403, "access_denied");
    }
    assertProblem(
        update(OCCURRENCES + UUID.randomUUID(), ADMIN, edit), 404, "event_occurrence_not_found");
    assertProblem(
        update(SERIES + UUID.randomUUID(), ADMIN, name("改善講座", "0")),
        404,
        "event_series_not_found");
    assertProblem(
        update(OCCURRENCES + id, ADMIN, fields("勉強会", "2026-02-30", NEXT_DATE, "0")),
        400,
        "invalid_event");

    var renamed = update(SERIES + series, SCOPED_ADMIN, name("改善講座", "0"));
    assertThat(renamed.statusCode()).isEqualTo(200);
    assertThat(body(renamed).path("name").stringValue()).isEqualTo("改善講座");
    assertThat(
            body(send(EVENTS, ADMIN, null))
                .path("series")
                .get(0)
                .path("occurrences")
                .findValues("name"))
        .extracting(JsonNode::stringValue)
        .containsExactlyInAnyOrder("月例勉強会", "別の開催回");
    var changed = update(OCCURRENCES + id, ADMIN, edit);
    assertThat(changed.statusCode()).isEqualTo(200);
    var occurrence = body(changed);
    assertThat(occurrence.path("id").stringValue()).isEqualTo(id);
    assertThat(occurrence.path("occurrenceNumber").intValue()).isEqualTo(1);
    assertThat(occurrence.path("startDate").stringValue()).isEqualTo(NEXT_DATE);
    assertThat(occurrence.path("endDate").stringValue()).isEqualTo("2026-12-08");
    assertThat(occurrence.path("state").stringValue()).isEqualTo("upcoming");
    assertProblem(update(OCCURRENCES + id, ADMIN, edit), 409, "event_edit_conflict");
    assertThat(
            body(send(EVENTS, ADMIN, null))
                .path("series")
                .get(0)
                .path("occurrences")
                .findValues("occurrenceNumber"))
        .extracting(JsonNode::intValue)
        .containsExactly(2, 1);

    assertThat(
            jdbc.sql(
                    """
        SELECT actor_id || ':' || previous_name || ':' || new_name
        FROM event_edit_audit ORDER BY id
        """)
                .query(String.class)
                .list())
        .containsExactly(SCOPED_ADMIN_ID + ":月例勉強会:改善講座", ADMIN_ID + ":月例勉強会:新しい開催回");
    assertThat(
            jdbc.sql(
                    """
        SELECT previous_start_date || ':' || previous_end_date || ':' || new_start_date || ':' || new_end_date
        FROM event_edit_audit WHERE occurrence_id IS NOT NULL
        """)
                .query(String.class)
                .single())
        .isEqualTo("2026-12-06:2026-12-07:2026-12-07:2026-12-08");
  }

  @Test
  void timeIsReadAfterTheOccurrenceLockAndEndedOccurrencesOnlyAllowNameChanges() throws Exception {
    clock.set(BEFORE);
    var id = occurrenceId(create(START_DATE, NEXT_DATE));
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var worker = Executors.newSingleThreadExecutor()) {
      blocker.setAutoCommit(false);
      try (var lock =
          blocker.prepareStatement("SELECT id FROM event_occurrences WHERE id = ? FOR UPDATE")) {
        lock.setObject(1, UUID.fromString(id));
        lock.executeQuery().close();
      }
      var pending =
          worker.submit(
              () -> update(OCCURRENCES + id, ADMIN, fields("開催中編集", NEXT_DATE, NEXT_DATE, "0")));
      try {
        awaitWaitingStatements(observer, EDIT_LOCK, 1);
        clock.set(START);
      } finally {
        blocker.commit();
      }
      assertProblem(pending.get(10, TimeUnit.SECONDS), 409, "event_edit_start_locked");
    }
    assertProblem(
        update(OCCURRENCES + id, ADMIN, fields("短縮", START_DATE, START_DATE, "0")),
        409,
        "event_edit_end_shortened");
    clock.set("2026-12-07T15:00:00Z");
    assertProblem(
        update(OCCURRENCES + id, ADMIN, fields("延長", START_DATE, "2026-12-08", "0")),
        409,
        "event_edit_period_ended");
    var rename = update(OCCURRENCES + id, ADMIN, fields("終了後の修正", START_DATE, NEXT_DATE, "0"));
    assertThat(rename.statusCode()).isEqualTo(200);
    assertThat(body(rename).path("state").stringValue()).isEqualTo("ended");
    assertThat(countAudit()).isEqualTo(1);
  }

  @Test
  void upcomingOccurrenceCanMoveToTodayButNeverToYesterday() throws Exception {
    clock.set(START);
    var id = occurrenceId(create(NEXT_DATE, "2026-12-08"));
    var path = OCCURRENCES + id;
    assertProblem(
        update(path, ADMIN, fields("昨日", "2026-12-05", START_DATE, "0")),
        409,
        "event_edit_past_date");
    var changed = update(path, ADMIN, fields("今日", START_DATE, START_DATE, "0"));
    assertThat(changed.statusCode()).isEqualTo(200);
    assertThat(body(changed).path("state").stringValue()).isEqualTo("in_progress");
    assertThat(body(changed).path("startDate").stringValue()).isEqualTo(START_DATE);
    assertThat(countAudit()).isEqualTo(1);
  }

  @Test
  void hideLocksOutAnEditAndRestoringDoesNotRevalidateTheOldForm() throws Exception {
    clock.set(BEFORE);
    var id = occurrenceId(create(START_DATE, NEXT_DATE));
    var path = OCCURRENCES + id;
    var stale = fields("古い入力", START_DATE, NEXT_DATE, "0");
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.createStatement()) {
        statement.execute("LOCK TABLE event_occurrence_visibility_audit IN SHARE MODE");
      }
      var hide = pool.submit(() -> send(path + "/hide", ADMIN, null, "POST"));
      HttpResponse<String> rejected;
      try {
        awaitWaitingStatements(observer, "INSERT INTO event_occurrence_visibility_audit%", 1);
        var edit = pool.submit(() -> update(path, SCOPED_ADMIN, stale));
        awaitWaitingStatements(observer, EDIT_LOCK, 1);
        blocker.commit();
        rejected = edit.get(10, TimeUnit.SECONDS);
      } finally {
        blocker.rollback();
      }
      assertThat(hide.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
      assertProblem(rejected, 409, "event_occurrence_hidden");
    }
    assertThat(send(path + "/restore", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    assertProblem(update(path, ADMIN, stale), 409, "event_edit_conflict");
    assertThat(countAudit()).isZero();
    var fresh = update(path, ADMIN, fields("復元後の編集", START_DATE, NEXT_DATE, "2"));
    assertThat(fresh.statusCode()).isEqualTo(200);
    assertThat(body(fresh).path("editRevision").stringValue()).isEqualTo("3");
  }

  @Test
  void concurrentEditsFromTheSameRevisionHaveOneWinnerAndOneAuditRow() throws Exception {
    clock.set(BEFORE);
    var id = occurrenceId(create(START_DATE, NEXT_DATE));
    var path = OCCURRENCES + id;
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      try (var lock =
          blocker.prepareStatement("SELECT id FROM event_occurrences WHERE id = ? FOR UPDATE")) {
        lock.setObject(1, UUID.fromString(id));
        lock.executeQuery().close();
      }
      var first = pool.submit(() -> update(path, ADMIN, fields("第一案", START_DATE, NEXT_DATE, "0")));
      var second =
          pool.submit(() -> update(path, SCOPED_ADMIN, fields("第二案", START_DATE, NEXT_DATE, "0")));
      try {
        awaitWaitingStatements(observer, EDIT_LOCK, 2);
      } finally {
        blocker.commit();
      }
      assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
          .extracting(HttpResponse::statusCode)
          .containsExactlyInAnyOrder(200, 409);
    }
    assertThat(countAudit()).isEqualTo(1);
  }

  @Test
  void anEditThatCommitsFirstIsRetainedThroughTheWaitingHideAndLaterRestore() throws Exception {
    clock.set(BEFORE);
    var id = occurrenceId(create(START_DATE, NEXT_DATE));
    var path = OCCURRENCES + id;
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.createStatement()) {
        statement.execute("LOCK TABLE event_edit_audit IN SHARE MODE");
      }
      var edit =
          pool.submit(() -> update(path, ADMIN, fields("先に保存した名称", START_DATE, NEXT_DATE, "0")));
      try {
        awaitWaitingStatements(observer, "INSERT INTO event_edit_audit%", 1);
        var hide = pool.submit(() -> send(path + "/hide", ADMIN, null, "POST"));
        awaitWaitingStatements(observer, "SELECT o.id%FOR NO KEY UPDATE OF o%", 1);
        blocker.commit();
        assertThat(hide.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
      } finally {
        blocker.rollback();
      }
      assertThat(edit.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
    }
    assertThat(send(path + "/restore", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    var restored = body(send(EVENTS, ADMIN, null)).path("series").get(0).path("occurrences").get(0);
    assertThat(restored.path("name").stringValue()).isEqualTo("先に保存した名称");
    assertThat(restored.path("editRevision").stringValue()).isEqualTo("3");
    assertThat(countAudit()).isEqualTo(1);
  }

  @Test
  void extendingKeepsQrAndStoredTimesAndUsesNewDatesAndNamesInReports() throws Exception {
    clock.set(BEFORE);
    var event = create(START_DATE, START_DATE);
    var id = occurrenceId(event);
    var qrPath = OCCURRENCES + id + "/qr";
    var issued = send(qrPath, ADMIN, null, "POST");
    assertThat(issued.statusCode()).isEqualTo(201);
    var original = qrToken(issued);
    clock.set(START);
    var first = receive(id, original);
    assertThat(first.statusCode()).isEqualTo(201);
    String firstTime = body(first).path("recordedAt").stringValue();
    var extension = update(OCCURRENCES + id, ADMIN, fields("勉強会 延長", START_DATE, NEXT_DATE, "0"));
    assertThat(extension.statusCode()).isEqualTo(200);
    assertThat(qrToken(send(qrPath, ADMIN, null))).isEqualTo(original);
    assertThat(body(receive(id, original)).path("recordedAt").stringValue()).isEqualTo(firstTime);

    clock.set(NEXT_DAY);
    var second = receive(id, original);
    assertThat(second.statusCode()).isEqualTo(201);
    assertThat(body(second).path("attendanceDate").stringValue()).isEqualTo(NEXT_DATE);
    assertThat(body(second).path("occurrenceName").stringValue()).isEqualTo("勉強会 延長");
    assertThat(jdbc.sql("SELECT count(*) FROM event_attendances").query(Long.class).single())
        .isEqualTo(2);
    var seriesCsv = send(READ + "series/" + seriesId(event) + "/export", ORGANIZER, null);
    assertThat(seriesCsv.statusCode()).isEqualTo(200);
    assertThat(seriesCsv.body())
        .contains(
            "2026-12-06,2026-12-07,1,勉強会 延長,2026-12-06,出席,社員A,東日本営業課,2026-12-06 00:00:00",
            "2026-12-06,2026-12-07,1,勉強会 延長,2026-12-07,出席,社員A,東日本営業課,2026-12-07 00:00:00");
    var dailyCsv = send(READ + "occurrences/" + id + "/export?date=" + NEXT_DATE, ORGANIZER, null);
    assertThat(dailyCsv.statusCode()).isEqualTo(200);
    assertThat(dailyCsv.body())
        .contains("出席,社員A,東日本営業課,2026-12-07 00:00:00")
        .doesNotContain("2026-12-06");
    assertProblem(
        send(READ + "series/" + seriesId(event) + "/export", ADMIN, null), 403, "access_denied");

    var replacement = send(qrPath + "/rotate", ADMIN, "{\"expectedRevision\":\"1\"}");
    assertThat(replacement.statusCode()).isEqualTo(200);
    assertThat(
            update(OCCURRENCES + id, ADMIN, fields("勉強会 再延長", START_DATE, "2026-12-08", "1"))
                .statusCode())
        .isEqualTo(200);
    assertProblem(receive(id, original), 410, "invalid_qr");
    assertThat(qrToken(send(qrPath, ADMIN, null))).isEqualTo(qrToken(replacement));
  }

  @Test
  void failingToSaveAuditRollsBackNameDatesAndRevision() throws Exception {
    clock.set(BEFORE);
    var event = create(START_DATE, NEXT_DATE);
    var id = occurrenceId(event);
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "ALTER TABLE event_edit_audit ADD CONSTRAINT reject_edit CHECK (new_name <> '保存失敗') NOT VALID");
      try {
        assertProblem(
            update(SERIES + seriesId(event), ADMIN, name("保存失敗", "0")), 500, "storage_error");
        assertProblem(
            update(OCCURRENCES + id, ADMIN, fields("保存失敗", NEXT_DATE, NEXT_DATE, "0")),
            500,
            "storage_error");
      } finally {
        statement.executeUpdate("ALTER TABLE event_edit_audit DROP CONSTRAINT reject_edit");
      }
    }
    assertThat(countAudit()).isZero();
    assertThat(body(send(EVENTS, ADMIN, null)).path("series").get(0)).isEqualTo(event);
  }

  private JsonNode create(String start, String end) throws Exception {
    var response =
        send(
            EVENTS,
            ADMIN,
            "{\"name\":\"月例勉強会\",\"startDate\":\"" + start + "\",\"endDate\":\"" + end + "\"}");
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response);
  }

  private long countAudit() {
    return jdbc.sql("SELECT count(*) FROM event_edit_audit").query(Long.class).single();
  }

  private HttpResponse<String> update(String path, String actor, String payload) throws Exception {
    return send(path, actor, payload, "PUT");
  }

  private HttpResponse<String> receive(String id, String qr) throws Exception {
    return send(
        "/api/v1/me/event-attendances",
        EMPLOYEE_A,
        "{\"occurrenceId\":\"" + id + "\",\"qrToken\":\"" + qr + "\"}");
  }

  private static String name(String name, String revision) {
    return "{\"name\":\"" + name + "\",\"expectedRevision\":\"" + revision + "\"}";
  }

  private static String fields(String name, String start, String end, String revision) {
    return "{\"name\":\""
        + name
        + "\",\"startDate\":\""
        + start
        + "\",\"endDate\":\""
        + end
        + "\",\"expectedRevision\":\""
        + revision
        + "\"}";
  }

  private static String qrToken(HttpResponse<String> result) {
    return body(result).path("current").path("token").stringValue();
  }

  private static String seriesId(JsonNode event) {
    return event.path("id").stringValue();
  }

  private static String occurrenceId(JsonNode event) {
    return event.path("occurrences").get(0).path("id").stringValue();
  }
}
