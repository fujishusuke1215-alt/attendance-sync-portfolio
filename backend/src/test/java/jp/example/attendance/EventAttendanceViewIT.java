package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class EventAttendanceViewIT extends PostgresApiTestSupport {
  private static final String CATALOG = "/api/v1/event-attendance/series";
  private static final String TEAM = "/api/v1/team-attendance";
  private static final String ADMIN_EVENTS = "/api/v1/admin/events";
  private static final String MISSING = "00000000-0000-4000-8000-000000000099";
  private static final String DAY_ONE = "2026-12-06";
  private static final String DAY_TWO = "2026-12-07";
  private static final String DAY_THREE = "2026-12-08";
  private static final String SERIES_HEADER = "\uFEFF開始日,終了日,第N回,イベント名,対象日,区分,氏名,所属,受付時刻\r\n";

  @Test
  void organizerChangesTakeEffectOnTheNextRequestWithoutChangingAnExistingDepartmentScope()
      throws Exception {
    var id = createOccurrence();
    clock.set("2026-12-05T15:30:00Z");
    addAttendance(id, A_ID, DAY_ONE);
    addAttendance(id, B_ID, DAY_ONE);
    String series = ok(CATALOG, ORGANIZER).path("series").get(0).path("id").stringValue();
    String allDates = CATALOG + "/" + series + "/export";
    var paths = List.of(CATALOG, occurrence(id, DAY_ONE), export(id, DAY_ONE), allDates);
    String assignment = PERMISSION_TARGET + "00000000-0000-4000-8000-000000000004/event-organizer";
    String teamPath = TEAM + "?date=" + DAY_ONE;
    var originalTeam = ok(teamPath, MANAGER);
    assertThat(names(eventFromTeam(originalTeam, id).path("attendees"))).containsExactly("社員A");
    for (String path : paths) assertProblem(send(path, MANAGER, null), 403, "access_denied");

    assertThat(body(send(assignment, ADMIN, null, "PUT")).path("changed").booleanValue()).isTrue();
    assertProfileViewers(MANAGER, true, true);
    assertThat(ok(CATALOG, MANAGER).path("series").size()).isEqualTo(1);
    assertThat(names(ok(occurrence(id, DAY_ONE), MANAGER).path("event").path("attendees")))
        .containsExactlyInAnyOrder("社員A", "社員B");
    for (String csv : List.of(export(id, DAY_ONE), allDates)) {
      var response = send(csv, MANAGER, null);
      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).contains("出席,社員A,東日本営業課,", "出席,社員B,基盤開発課,");
    }
    assertProblem(send(ADMIN_EVENTS, MANAGER, null), 403, "access_denied");
    assertThat(ok(teamPath, MANAGER)).isEqualTo(originalTeam);

    assertThat(body(send(assignment, ADMIN, null, "DELETE")).path("changed").booleanValue())
        .isTrue();
    for (String path : paths) assertProblem(send(path, MANAGER, null), 403, "access_denied");
    assertProfileViewers(MANAGER, true, false);
    assertThat(ok(teamPath, MANAGER)).isEqualTo(originalTeam);
  }

  @Test
  void separatesRoleAndDepartmentScopeForTheSameOccurrenceAndDay() throws Exception {
    var id = createOccurrence();
    String eventQr = issueEventQr(id);
    clock.set("2026-12-05T15:00:00Z");
    assertThat(receive(id, eventQr, EMPLOYEE_A).statusCode()).isEqualTo(201);
    assertThat(receive(id, eventQr, EMPLOYEE_B).statusCode()).isEqualTo(201);
    assertThat(receive(id, eventQr, EMPLOYEE_B).statusCode()).isEqualTo(200);
    addAttendance(id, "00000000-0000-4000-8000-000000000008", DAY_ONE);
    addAttendance(id, "00000000-0000-4000-8000-000000000009", DAY_ONE);

    var team = ok(TEAM + "?date=" + DAY_ONE, COMBINED);
    assertThat(names(team.path("members"))).doesNotContain("社員B");
    var scoped = eventFromTeam(team, id).path("attendees");
    assertThat(names(scoped)).containsExactlyInAnyOrder("社員A", "社員C", "社員D");
    assertThat(scoped.toString()).doesNotContain(B_ID, "技術本部");
    assertThat(departments(scoped, "社員C")).containsExactly("西日本営業課");
    assertThat(departments(scoped, "社員D")).containsExactly("法人営業部");
    assertThat(eventFromTeam(ok(TEAM + "?date=" + DAY_ONE, MANAGER), id).path("attendees"))
        .isEqualTo(scoped);
    assertThat(
            names(eventFromTeam(ok(TEAM + "?date=" + DAY_ONE, SCOPED_ADMIN), id).path("attendees")))
        .containsExactly("社員D");

    var all = ok(occurrence(id, DAY_ONE), COMBINED).path("event").path("attendees");
    assertThat(names(all)).containsExactlyInAnyOrder("社員A", "社員B", "社員C", "社員D");
    assertThat(departments(all, "社員D")).containsExactlyInAnyOrder("法人営業部", "営業企画部", "品質保証部");
    assertThat(departments(all, "社員B")).containsExactly("基盤開発課");
    assertThat(ok(occurrence(id, DAY_ONE), ORGANIZER).path("event").path("attendees"))
        .isEqualTo(all);
    assertThat(attendee(all, "社員A").path("recordedAt").stringValue())
        .isEqualTo("2026-12-05T15:00:00Z");
    assertThat(jdbc.sql("SELECT count(*) FROM attendance_check_ins").query(Long.class).single())
        .isZero();
  }

  @Test
  void organizerViewAndBothExportsUseCurrentDepartmentsForPastAttendance() throws Exception {
    var id = createOccurrence();
    clock.set("2026-12-07T04:00:00Z");
    addAttendance(id, A_ID, DAY_ONE);
    addAttendance(id, B_ID, DAY_ONE);

    jdbc.sql(
            """
        UPDATE employee_department_memberships SET active = false, deactivated_at = now()
        WHERE employee_id = :employee AND department_id = 'support'
        """)
        .param("employee", UUID.fromString(A_ID))
        .update();
    jdbc.sql(
            """
        INSERT INTO employee_department_memberships (employee_id, department_id)
        VALUES (:employee, 'sales_west')
        """)
        .param("employee", UUID.fromString(A_ID))
        .update();
    jdbc.sql("UPDATE departments SET active = false WHERE id = 'platform_development'").update();

    var attendees = ok(occurrence(id, DAY_ONE), ORGANIZER).path("event").path("attendees");
    assertThat(departments(attendees, "社員A")).containsExactly("西日本営業課");
    assertThat(departments(attendees, "社員B")).isEmpty();
    String series = ok(CATALOG, ORGANIZER).path("series").get(0).path("id").stringValue();
    for (String path : List.of(export(id, DAY_ONE), CATALOG + "/" + series + "/export")) {
      var csv = send(path, ORGANIZER, null);
      assertThat(csv.statusCode()).isEqualTo(200);
      assertThat(csv.body())
          .contains("出席,社員A,西日本営業課,2026-12-06 09:30:00", "出席,社員B,,2026-12-06 09:30:00");
    }
  }

  @Test
  void rejectsUnauthorizedRolesAndInactiveOrganizersForBothOrganizerEndpoints() throws Exception {
    var id = createOccurrence();
    clock.set("2026-12-06T01:00:00Z");
    for (String path : List.of(CATALOG, occurrence(id, DAY_ONE), occurrence(MISSING, DAY_ONE))) {
      assertUnauthorized(send(path, null, null));
      for (String actor : List.of(MANAGER, ADMIN, SCOPED_ADMIN, EMPLOYEE_A)) {
        assertProblem(send(path, actor, null), 403, "access_denied");
      }
    }
    for (String actor : List.of(ORGANIZER, ADMIN, EMPLOYEE_A, UNASSIGNED_MANAGER)) {
      assertProblem(send(TEAM, actor, null), 403, "access_denied");
    }
    assertProblem(send(ADMIN_EVENTS, ORGANIZER, null), 403, "access_denied");
    assertProblem(send(ADMIN_EVENTS, COMBINED, null), 403, "access_denied");

    assertProfileViewers(ORGANIZER, false, true);
    assertProfileViewers(COMBINED, true, true);
    assertProfileViewers(MANAGER, true, false);
    assertProfileViewers(ADMIN, false, false);
    assertProfileViewers(EMPLOYEE_A, false, false);

    jdbc.sql("UPDATE employees SET active = false WHERE id = CAST(:id AS uuid)")
        .param("id", "00000000-0000-4000-8000-000000000010")
        .update();
    assertProblem(send(CATALOG, ORGANIZER, null), 403, "access_denied");
    assertProblem(send(occurrence(id, DAY_ONE), ORGANIZER, null), 403, "access_denied");
  }

  @Test
  void catalogAndDailyListsUseOnlyTheSelectedOccurrenceAndJstDate() throws Exception {
    clock.set("2026-12-07T15:00:00Z");
    var empty = ok(CATALOG, ORGANIZER);
    assertThat(empty.path("today").stringValue()).isEqualTo(DAY_THREE);
    assertThat(empty.path("series").size()).isZero();
    var id = createOccurrence();
    var other = createOccurrence();
    addAttendance(id, A_ID, DAY_ONE);
    addAttendance(id, B_ID, DAY_TWO);
    addAttendance(other, A_ID, DAY_TWO);

    var catalog = ok(CATALOG, ORGANIZER);
    assertThat(catalog.path("series").size()).isEqualTo(2);
    var first = catalog.path("series").get(0).path("occurrences").get(0);
    assertThat(first.path("startDate").stringValue()).isEqualTo(DAY_ONE);
    assertThat(first.path("endDate").stringValue()).isEqualTo(DAY_THREE);
    assertThat(first.has("occurrenceNumber")).isFalse();
    assertThat(first.has("token")).isFalse();
    assertThat(names(ok(occurrence(id, DAY_ONE), ORGANIZER).path("event").path("attendees")))
        .containsExactly("社員A");
    assertThat(names(ok(occurrence(id, DAY_TWO), ORGANIZER).path("event").path("attendees")))
        .containsExactly("社員B");
    assertThat(ok(occurrence(id, DAY_THREE), ORGANIZER).path("event").path("attendees").size())
        .isZero();
    var teamSecond = ok(TEAM + "?date=" + DAY_TWO, COMBINED);
    assertThat(eventFromTeam(teamSecond, id).path("attendees").size()).isZero();
    assertThat(names(eventFromTeam(teamSecond, other).path("attendees"))).containsExactly("社員A");
    assertThat(ok(TEAM + "?date=2026-12-05", COMBINED).path("events").size()).isZero();

    clock.set("2026-12-08T15:00:00Z");
    assertProblem(send(occurrence(id, "2026-12-09"), ORGANIZER, null), 400, "invalid_event_date");
    assertProblem(send(occurrence(id, "2026-12-10"), ORGANIZER, null), 400, "invalid_date");
    assertProblem(send(occurrence(id, "2026-12-05"), ORGANIZER, null), 400, "invalid_event_date");
    assertProblem(send(occurrence(id, "2026-02-30"), ORGANIZER, null), 400, "invalid_date");
    assertProblem(
        send(occurrence(MISSING, DAY_ONE), ORGANIZER, null), 404, "event_occurrence_not_found");
  }

  @Test
  void csvChecksTheOrganizerRoleAndTheSelectedOccurrenceAndDate() throws Exception {
    var id = createOccurrence();
    clock.set("2026-12-07T04:00:00Z");
    var path = export(id, DAY_ONE);
    assertUnauthorized(send(path, null, null));
    for (String actor : List.of(MANAGER, ADMIN, SCOPED_ADMIN, EMPLOYEE_A)) {
      var denied = send(path, actor, null);
      assertProblem(denied, 403, "access_denied");
      assertThat(denied.headers().firstValue("Content-Disposition")).isEmpty();
    }
    assertProblem(send(export(id, DAY_THREE), ORGANIZER, null), 400, "invalid_date");
    assertProblem(send(export(id, "2026-12-05"), ORGANIZER, null), 400, "invalid_event_date");
    assertProblem(send(export(id, "2026-02-30"), ORGANIZER, null), 400, "invalid_date");
    assertProblem(
        send(export(MISSING, DAY_ONE), ORGANIZER, null), 404, "event_occurrence_not_found");
    assertProblem(send(path.substring(0, path.indexOf('?')), ORGANIZER, null), 400, "invalid_date");
    jdbc.sql(
            "DELETE FROM event_organizers WHERE employee_id = '00000000-0000-4000-8000-000000000010'")
        .update();
    assertProblem(send(path, ORGANIZER, null), 403, "access_denied");
    assertThat(send(path, COMBINED, null).statusCode()).isEqualTo(200);
  }

  @Test
  void csvContainsExactJstDayAttendanceAndOtherEligibleEmployeesAsAbsent() throws Exception {
    var id = createOccurrence();
    var other = createOccurrence();
    clock.set("2026-12-08T04:00:00Z");
    addAttendance(id, A_ID, DAY_ONE);
    addAttendance(id, "00000000-0000-4000-8000-000000000008", DAY_ONE);
    addAttendance(id, "00000000-0000-4000-8000-000000000009", DAY_ONE);
    addAttendance(id, B_ID, DAY_TWO);
    addAttendance(other, B_ID, DAY_ONE);
    jdbc.sql(
            """
        UPDATE employees SET active = false WHERE id IN (
            '00000000-0000-4000-8000-000000000003', '00000000-0000-4000-8000-000000000008')
        """)
        .update();
    var first = send(export(id, DAY_ONE), ORGANIZER, null);
    assertThat(first.statusCode()).isEqualTo(200);
    assertThat(first.headers().firstValue("Content-Disposition"))
        .contains("attachment; filename=\"event-attendance-" + id + "-20261206.csv\"");
    assertThat(first.headers().firstValue("Content-Type"))
        .hasValueSatisfying(
            header ->
                assertThat(header.toLowerCase(java.util.Locale.ROOT))
                    .contains("text/csv", "charset=utf-8"));
    assertThat(first.headers().firstValue("Cache-Control"))
        .hasValueSatisfying(header -> assertThat(header).contains("no-store"));
    assertThat(first.body())
        .startsWith("\uFEFF区分,氏名,所属,受付時刻\r\n")
        .contains("出席,社員A,東日本営業課,2026-12-06 09:30:00\r\n", "欠席,社員B,基盤開発課,\r\n")
        .doesNotContain("出席,社員B", "2026-12-07", "社員C", "閲覧テスト利用者");
    long activeEmployeeCount =
        jdbc.sql("SELECT count(*) FROM employees WHERE active").query(Long.class).single();
    assertThat(first.body().lines().filter(line -> line.startsWith("欠席,")).count())
        .isEqualTo(activeEmployeeCount - 2);
    assertThat(first.body().split("\r\n"))
        .anySatisfy(
            row ->
                assertThat(row)
                    .startsWith("出席,社員D,")
                    .contains("法人営業部", "営業企画部", "品質保証部")
                    .endsWith(",2026-12-06 09:30:00"));
    assertThat(send(export(id, DAY_ONE), COMBINED, null).body()).isEqualTo(first.body());
    var second = send(export(id, DAY_TWO), ORGANIZER, null);
    assertThat(second.statusCode()).isEqualTo(200);
    assertThat(second.body())
        .contains("出席,社員B,基盤開発課,2026-12-07 09:30:00\r\n", "欠席,社員A,東日本営業課,\r\n")
        .doesNotContain("2026-12-06");
    assertThat(send(export(id, DAY_THREE), ORGANIZER, null).body())
        .contains("欠席,社員A,")
        .doesNotContain("出席,");
    assertThat(names(ok(occurrence(id, DAY_ONE), ORGANIZER).path("event").path("attendees")))
        .containsExactlyInAnyOrder("社員A", "社員C", "社員D");
  }

  @Test
  void seriesCsvKeepsHiddenNumbersAndMatchesIndividualRowsForEachVisibleDay() throws Exception {
    var created =
        send(
            ADMIN_EVENTS,
            ADMIN,
            "{\"name\":\"冬の勉強会\",\"startDate\":\""
                + DAY_ONE
                + "\",\"endDate\":\""
                + DAY_THREE
                + "\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    var series = body(created).path("id").stringValue();
    var first = body(created).path("occurrences").get(0).path("id").stringValue();
    var hidden = addOccurrence(series, "非表示の回", DAY_ONE);
    var third = addOccurrence(series, "追加の回", DAY_TWO);
    addOccurrence(series, "未来の回", DAY_THREE);
    var different = createOccurrence();
    clock.set("2026-12-07T14:59:59Z");
    addAttendance(first, A_ID, DAY_ONE);
    addAttendance(first, B_ID, DAY_TWO);
    addAttendance(first, A_ID, DAY_THREE);
    addAttendance(hidden, B_ID, DAY_ONE);
    addAttendance(third, A_ID, DAY_TWO);
    addAttendance(different, B_ID, DAY_ONE);
    jdbc.sql("UPDATE event_occurrences SET hidden_at = now() WHERE id = :id")
        .param("id", UUID.fromString(hidden))
        .update();
    jdbc.sql(
            "UPDATE employees SET active = false WHERE id = '00000000-0000-4000-8000-000000000003'")
        .update();

    var path = CATALOG + "/" + series + "/export";
    assertUnauthorized(send(path, null, null));
    for (String actor : List.of(MANAGER, ADMIN, SCOPED_ADMIN, EMPLOYEE_A)) {
      assertProblem(send(path, actor, null), 403, "access_denied");
    }
    assertProblem(
        send(CATALOG + "/" + MISSING + "/export", ORGANIZER, null), 404, "event_series_not_found");
    var result = send(path, ORGANIZER, null);
    assertThat(result.statusCode()).isEqualTo(200);
    assertThat(result.headers().firstValue("Content-Disposition"))
        .contains("attachment; filename=\"event-attendance-series-" + series + ".csv\"");
    assertThat(result.body())
        .startsWith(SERIES_HEADER)
        .contains(
            DAY_ONE
                + ","
                + DAY_ONE
                + ",2,非表示の回,"
                + DAY_ONE
                + ",出席,社員B,基盤開発課,2026-12-06 09:30:00\r\n")
        .doesNotContain("未来の回", "架空の勉強会", "閲覧テスト利用者");
    long activeEmployeeCount =
        jdbc.sql("SELECT count(*) FROM employees WHERE active").query(Long.class).single();
    assertThat(result.body().lines().skip(1).toList())
        .hasSize(Math.toIntExact(activeEmployeeCount * 4));
    assertDayMatches(
        result.body(), DAY_ONE + "," + DAY_THREE + ",1,冬の勉強会," + DAY_ONE, first, DAY_ONE);
    assertDayMatches(
        result.body(), DAY_ONE + "," + DAY_THREE + ",1,冬の勉強会," + DAY_TWO, first, DAY_TWO);
    assertDayMatches(result.body(), DAY_TWO + "," + DAY_TWO + ",3,追加の回," + DAY_TWO, third, DAY_TWO);
    assertThat(send(path, COMBINED, null).body()).isEqualTo(result.body());
    assertThat(ok(CATALOG, ORGANIZER).toString()).doesNotContain(hidden, "非表示の回");
    assertThat(ok(TEAM + "?date=" + DAY_ONE, MANAGER).toString()).doesNotContain(hidden);
    assertProblem(
        send(export(hidden, DAY_ONE), ORGANIZER, null), 404, "event_occurrence_not_found");

    jdbc.sql("UPDATE event_occurrences SET hidden_at = now() WHERE series_id = :id")
        .param("id", UUID.fromString(series))
        .update();
    assertThat(ok(CATALOG, ORGANIZER).toString())
        .contains("\"id\":\"" + series + "\",\"name\":\"冬の勉強会\",\"occurrences\":[]");
    assertThat(send(path, ORGANIZER, null).body()).isEqualTo(result.body());
  }

  @Test
  void seriesWithOnlyFutureOccurrencesReturnsTheCsvHeader() throws Exception {
    var response =
        send(ADMIN_EVENTS, ADMIN, "{\"name\":\"次回予定\",\"startDate\":\"" + DAY_THREE + "\"}");
    assertThat(response.statusCode()).isEqualTo(201);
    clock.set("2026-12-07T14:59:59Z");
    var series = body(response).path("id").stringValue();
    var report = send(CATALOG + "/" + series + "/export", ORGANIZER, null);
    assertThat(report.statusCode()).isEqualTo(200);
    assertThat(report.body()).isEqualTo(SERIES_HEADER);
  }

  private void assertDayMatches(String seriesCsv, String pathPrefix, String id, String day)
      throws Exception {
    String prefix = pathPrefix + ",";
    var actual =
        seriesCsv
            .lines()
            .filter(line -> line.startsWith(prefix))
            .map(line -> line.substring(prefix.length()))
            .toList();
    var individual = send(export(id, day), ORGANIZER, null);
    assertThat(individual.statusCode()).isEqualTo(200);
    assertThat(actual).isNotEmpty().isEqualTo(individual.body().lines().skip(1).toList());
  }

  private String addOccurrence(String series, String name, String date) throws Exception {
    var response =
        send(
            "/api/v1/admin/event-series/" + series + "/events",
            ADMIN,
            "{\"name\":\"" + name + "\",\"startDate\":\"" + date + "\"}");
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response).path("id").stringValue();
  }

  private String createOccurrence() throws Exception {
    var response =
        send(
            ADMIN_EVENTS,
            ADMIN,
            """
        {"name":"架空の勉強会","startDate":"2026-12-06","endDate":"2026-12-08"}
        """);
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response).path("occurrences").get(0).path("id").stringValue();
  }

  private String issueEventQr(String id) throws Exception {
    var response = send("/api/v1/admin/event-occurrences/" + id + "/qr", ADMIN, null, "POST");
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response).path("current").path("token").stringValue();
  }

  private HttpResponse<String> receive(String id, String qr, String actor) throws Exception {
    return send(
        "/api/v1/me/event-attendances",
        actor,
        "{\"occurrenceId\":\"" + id + "\",\"qrToken\":\"" + qr + "\"}");
  }

  private void addAttendance(String occurrence, String employee, String day) {
    jdbc.sql(
            """
        INSERT INTO event_attendances (occurrence_id, employee_id, attendance_date, recorded_at)
        VALUES (:occurrence, :employee, :date, :recordedAt)
        """)
        .param("occurrence", UUID.fromString(occurrence))
        .param("employee", UUID.fromString(employee))
        .param("date", LocalDate.parse(day))
        .param("recordedAt", OffsetDateTime.parse(day + "T09:30:00+09:00"))
        .update();
  }

  private void assertProfileViewers(String actor, boolean team, boolean events) throws Exception {
    var profile = ok("/api/v1/me", actor);
    assertThat(profile.path("canViewTeamAttendance").booleanValue()).isEqualTo(team);
    assertThat(profile.path("canViewEventAttendance").booleanValue()).isEqualTo(events);
  }

  private JsonNode ok(String path, String actor) throws Exception {
    var response = send(path, actor, null);
    assertThat(response.statusCode()).isEqualTo(200);
    return body(response);
  }

  private static String occurrence(String id, String day) {
    return "/api/v1/event-attendance/occurrences/" + id + "?date=" + day;
  }

  private static String export(String id, String day) {
    return "/api/v1/event-attendance/occurrences/" + id + "/export?date=" + day;
  }

  private static JsonNode eventFromTeam(JsonNode team, String id) {
    return StreamSupport.stream(team.path("events").spliterator(), false)
        .filter(event -> event.path("occurrenceId").stringValue().equals(id))
        .findFirst()
        .orElseThrow();
  }

  private static JsonNode attendee(JsonNode list, String name) {
    return StreamSupport.stream(list.spliterator(), false)
        .filter(person -> person.path("displayName").stringValue().equals(name))
        .findFirst()
        .orElseThrow();
  }

  private static List<String> names(JsonNode entries) {
    return StreamSupport.stream(entries.spliterator(), false)
        .map(entry -> entry.path("displayName").stringValue())
        .toList();
  }

  private static List<String> departments(JsonNode entries, String name) {
    return StreamSupport.stream(attendee(entries, name).path("departments").spliterator(), false)
        .map(JsonNode::stringValue)
        .toList();
  }
}
