package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class EventApiIT extends PostgresApiTestSupport {
  private static final String EVENTS = "/api/v1/admin/events";
  private static final String UNKNOWN = "00000000-0000-4000-8000-000000000099";
  private static final String EVENT =
      """
      {"name":"月例勉強会","startDate":"2026-12-06"}
      """;

  @Test
  void allocatesDistinctNumbersForConcurrentBackdatedAddsEvenWhenFirstIsHidden() throws Exception {
    var created = send(EVENTS, ADMIN, EVENT);
    assertThat(created.statusCode()).isEqualTo(201);
    UUID series = UUID.fromString(body(created).path("id").stringValue());
    jdbc.sql("UPDATE event_occurrences SET hidden_at = now() WHERE series_id = :id")
        .param("id", series)
        .update();
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      try (var lock =
          blocker.prepareStatement("SELECT id FROM event_series WHERE id = ? FOR UPDATE")) {
        lock.setObject(1, series);
        lock.executeQuery().close();
      }
      var first =
          pool.submit(
              () ->
                  send(
                      occurrences(series.toString()),
                      ADMIN,
                      "{\"name\":\"遡及の回\",\"startDate\":\"2026-12-01\"}"));
      var second =
          pool.submit(
              () ->
                  send(
                      occurrences(series.toString()),
                      SCOPED_ADMIN,
                      "{\"name\":\"次の回\",\"startDate\":\"2026-12-07\"}"));
      try {
        awaitWaitingStatements(observer, "SELECT name, edit_revision,%FOR NO KEY UPDATE%");
      } finally {
        blocker.commit();
      }
      assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
      assertThat(second.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
    }
    assertThat(
            jdbc.sql(
                    "SELECT occurrence_number FROM event_occurrences WHERE series_id = :id ORDER BY occurrence_number")
                .param("id", series)
                .query(Long.class)
                .list())
        .containsExactly(1L, 2L, 3L);
    assertThat(
            jdbc.sql(
                    "SELECT occurrence_number FROM event_occurrences WHERE series_id = :id AND hidden_at IS NOT NULL")
                .param("id", series)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(list(ADMIN).get(0).path("occurrences").size()).isEqualTo(2);
  }

  @Test
  void emptyListAndCreationRequireAnActiveAdministratorRegardlessOfViewingAssignments()
      throws Exception {
    assertUnauthorized(send(EVENTS, null, null));
    assertUnauthorized(send(EVENTS, null, EVENT));
    assertUnauthorized(send(occurrences(UNKNOWN), null, EVENT));

    for (var actor : List.of(EMPLOYEE_A, MANAGER)) {
      assertProblem(send(EVENTS, actor, null), 403, "access_denied");
      assertProblem(send(EVENTS, actor, EVENT), 403, "access_denied");
      assertProblem(send(occurrences(UNKNOWN), actor, EVENT), 403, "access_denied");
    }
    assertThat(list(ADMIN).size()).isZero();
    assertThat(list(SCOPED_ADMIN).size()).isZero();
    assertThat(seriesCount()).isZero();
    jdbc.sql("UPDATE employees SET active = false WHERE id = :id")
        .param("id", UUID.fromString(SCOPED_ADMIN_ID))
        .update();
    assertProblem(send(EVENTS, SCOPED_ADMIN, null), 403, "access_denied");
    assertProblem(send(EVENTS, SCOPED_ADMIN, EVENT), 403, "access_denied");
  }

  @Test
  void createsAndListsDistinctOccurrencesWithStableIdsAndTokyoScheduleStates() throws Exception {
    clock.set("2026-12-05T14:59:59Z");
    var created =
        send(
            EVENTS,
            ADMIN,
            """
        {"name":"　月例勉強会　","startDate":"2026-12-06","endDate":"2026-12-07"}
        """);
    assertThat(created.statusCode()).isEqualTo(201);
    var series = body(created);
    var seriesId = series.path("id").stringValue();
    UUID.fromString(seriesId);
    assertThat(series.path("name").stringValue()).isEqualTo("月例勉強会");
    var first = series.path("occurrences").get(0);
    var firstId = first.path("id").stringValue();
    UUID.fromString(firstId);
    assertThat(first.path("name").stringValue()).isEqualTo("月例勉強会");
    assertThat(first.path("state").stringValue()).isEqualTo("upcoming");

    var added =
        send(
            occurrences(seriesId),
            SCOPED_ADMIN,
            """
        {"name":"振り返り","startDate":"2026-12-04"}
        """);
    assertThat(added.statusCode()).isEqualTo(201);
    var earlier = body(added);
    UUID earlierId = UUID.fromString(earlier.path("id").stringValue());
    assertThat(earlierId).isNotEqualTo(UUID.fromString(firstId));
    assertThat(earlier.path("endDate").stringValue()).isEqualTo("2026-12-04");
    assertThat(earlier.path("state").stringValue()).isEqualTo("ended");

    var rows = list(ADMIN);
    assertThat(rows.size()).isEqualTo(1);
    var items = rows.get(0).path("occurrences");
    assertThat(items.size()).isEqualTo(2);
    assertThat(items.get(0)).isEqualTo(earlier);
    assertThat(items.get(1)).isEqualTo(first);
    assertThat(items.get(0).path("occurrenceNumber").intValue()).isEqualTo(2);
    assertThat(items.get(1).path("occurrenceNumber").intValue()).isEqualTo(1);

    clock.set("2026-12-05T15:00:00Z");
    assertState("in_progress");
    clock.set("2026-12-07T14:59:59Z");
    assertState("in_progress");
    clock.set("2026-12-07T15:00:00Z");
    assertState("ended");
    assertThat(list(ADMIN).get(0).path("occurrences").get(1).path("id").stringValue())
        .isEqualTo(firstId);

    assertThat(
            jdbc.sql("SELECT series_id FROM event_occurrences WHERE id = :id")
                .param("id", earlierId)
                .query(UUID.class)
                .single())
        .isEqualTo(UUID.fromString(seriesId));
    assertThat(
            jdbc.sql("SELECT created_by FROM event_occurrences WHERE id = :id")
                .param("id", earlierId)
                .query(UUID.class)
                .single())
        .isEqualTo(UUID.fromString(SCOPED_ADMIN_ID));
    assertThat(seriesCount()).isEqualTo(1);
  }

  @Test
  void rejectsInvalidNamesDatesAndUnexpectedFieldsWithoutSaving() throws Exception {
    for (var payload :
        List.of(
            "{\"name\":\"　 \u00a0\",\"startDate\":\"2026-12-06\"}",
            "{\"name\":123,\"startDate\":\"2026-12-06\"}",
            "{\"name\":\"" + "あ".repeat(201) + "\",\"startDate\":\"2026-12-06\"}",
            "{\"name\":\"勉強会\",\"startDate\":\"2026-02-30\"}",
            "{\"name\":\"勉強会\",\"startDate\":\"0000-12-06\"}",
            "{\"name\":\"勉強会\",\"startDate\":\"2026-12-06\",\"endDate\":\"2026-12-05\"}",
            "{\"name\":\"勉強会\",\"startDate\":\"2026-12-06\",\"endDate\":false}",
            "{\"name\":\"勉強会\"}")) {
      assertProblem(send(EVENTS, ADMIN, payload), 400, "invalid_event");
    }
    assertProblem(
        send(
            EVENTS,
            ADMIN,
            """
        {"name":"勉強会","startDate":"2026-12-06","state":"ended"}
        """),
        400,
        "invalid_request");
    assertThat(seriesCount()).isZero();
    assertThat(list(ADMIN).size()).isZero();
  }

  @Test
  void rejectsUnknownSeriesAndKeepsOnlyValidOccurrences() throws Exception {
    assertProblem(send(occurrences(UNKNOWN), ADMIN, EVENT), 404, "event_series_not_found");
    assertProblem(send(occurrences("invalid-id"), ADMIN, EVENT), 400, "invalid_request");
    var created = send(EVENTS, SCOPED_ADMIN, EVENT);
    assertThat(created.statusCode()).isEqualTo(201);
    var id = body(created).path("id").stringValue();
    assertProblem(
        send(
            occurrences(id),
            ADMIN,
            """
        {"name":"追加回","startDate":"2026-13-01"}
        """),
        400,
        "invalid_event");
    assertThat(jdbc.sql("SELECT count(*) FROM event_occurrences").query(Long.class).single())
        .isEqualTo(1);
  }

  @Test
  void rollsBackSeriesIfItsFirstOccurrenceCannotBeStored() throws Exception {
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "ALTER TABLE event_occurrences ADD CONSTRAINT reject_first_event CHECK (name <> '月例勉強会') NOT VALID");
      try {
        assertProblem(send(EVENTS, ADMIN, EVENT), 500, "storage_error");
      } finally {
        statement.executeUpdate("ALTER TABLE event_occurrences DROP CONSTRAINT reject_first_event");
      }
    }
    assertThat(seriesCount()).isZero();
  }

  private void assertState(String state) throws Exception {
    assertThat(list(ADMIN).get(0).path("occurrences").get(1).path("state").stringValue())
        .isEqualTo(state);
  }

  private JsonNode list(String actor) throws Exception {
    var result = send(EVENTS, actor, null);
    assertThat(result.statusCode()).isEqualTo(200);
    return body(result).path("series");
  }

  private long seriesCount() {
    return jdbc.sql("SELECT count(*) FROM event_series").query(Long.class).single();
  }

  private static String occurrences(String id) {
    return "/api/v1/admin/event-series/" + id + "/events";
  }
}
