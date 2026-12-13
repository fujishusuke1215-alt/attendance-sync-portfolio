package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class CheckInApiIT extends PostgresApiTestSupport {
  private String issuedToken;
  private String issuedQr;

  @BeforeEach
  void issueAttendanceQr() throws Exception {
    issuedToken = issueQrToken();
    issuedQr = qrBody(issuedToken);
  }

  @Test
  void checksAuthenticationAndPermissionOnAllPersonalRoutes() throws Exception {
    assertUnauthorized(send(BASE, null, issuedQr));
    assertUnauthorized(send(TODAY, null, null));
    assertUnauthorized(send(BASE + "?month=2026-01", null, null));
    assertUnauthorized(send(TODAY, "X".repeat(43), null));

    assertProblem(send(BASE, OBSERVER, issuedQr), 403, "access_denied");
    assertProblem(send(TODAY, OBSERVER, null), 403, "access_denied");
    assertProblem(send(BASE + "?month=2026-01", OBSERVER, null), 403, "access_denied");

    var allowed = send(TODAY, EMPLOYEE_A, null);
    assertThat(allowed.statusCode()).isEqualTo(200);
    assertThat(allowed.headers().firstValue("Set-Cookie")).isEmpty();
    assertThat(allowed.headers().firstValue("Cache-Control"))
        .hasValueSatisfying(value -> assertThat(value).contains("no-store"));
    assertUnauthorized(send(TODAY, null, null));
  }

  @Test
  void scopesWritesAndReadsToTheAuthenticatedEmployee() throws Exception {
    clock.set("2026-01-07T00:15:01Z");
    var a = send(BASE, EMPLOYEE_A, issuedQr);
    assertThat(a.statusCode()).isEqualTo(201);
    assertThat(body(a).path("checkedAt").stringValue()).isEqualTo("2026-01-07T00:15:01Z");

    var bToday = send(TODAY, EMPLOYEE_B, null);
    assertThat(bToday.statusCode()).isEqualTo(200);
    assertThat(body(bToday).path("status").stringValue()).isEqualTo("not_yet");
    assertThat(body(bToday).path("checkedAt").isNull()).isTrue();

    var bMonth =
        send(
            BASE + "?month=2026-01&employeeId=00000000-0000-4000-8000-000000000001",
            EMPLOYEE_B,
            null);
    assertThat(bMonth.statusCode()).isEqualTo(200);
    assertThat(body(bMonth).path("items").size()).isZero();
    assertProblem(
        send("/api/v1/employees/00000000-0000-4000-8000-000000000001/check-ins", EMPLOYEE_B, null),
        403,
        "access_denied");

    assertProblem(
        send(
            BASE,
            EMPLOYEE_B,
            "{\"qrToken\":\""
                + issuedToken
                + "\",\"employeeId\":\"00000000-0000-4000-8000-000000000001\"}"),
        400,
        "invalid_request");

    clock.set("2026-01-07T00:20:01Z");
    var b = send(BASE, EMPLOYEE_B, issuedQr);
    assertThat(b.statusCode()).isEqualTo(201);
    assertThat(body(b).path("checkedAt").stringValue()).isEqualTo("2026-01-07T00:20:01Z");
    assertThat(body(send(BASE + "?month=2026-01", EMPLOYEE_A, null)).path("items").get(0))
        .isEqualTo(body(a));
    assertThat(body(send(BASE + "?month=2026-01", EMPLOYEE_B, null)).path("items").get(0))
        .isEqualTo(body(b));
    assertThat(rowsFor("2026-01-07")).isEqualTo(2);
  }

  @Test
  void rejectsMalformedInputAndUnknownQrWithoutSaving() throws Exception {
    clock.set("2026-02-01T00:10:00Z");
    for (String input : List.of("{", issuedQr + "{}", "null", "{\"profile\":{}}")) {
      assertProblem(send(BASE, EMPLOYEE_A, input), 400, "invalid_request");
    }
    assertProblem(
        send(BASE, EMPLOYEE_A, "{\"qrToken\":\"bad\",\"qrToken\":\"" + issuedToken + "\"}"),
        400,
        "invalid_request");
    for (String input :
        List.of(
            "{}",
            "{\"qrToken\":null}",
            "{\"qrToken\":1234567890123456789012}",
            "{\"qrToken\":\"bad\"}")) {
      assertProblem(send(BASE, EMPLOYEE_A, input), 400, "invalid_qr_format");
    }
    assertProblem(
        send(BASE, EMPLOYEE_A, "{\"qrToken\":\"" + "Z".repeat(22) + "\"}"), 410, "invalid_qr");

    for (String query :
        List.of(
            "",
            "?month=2026-2",
            "?month=2026-13",
            "?month=0000-01",
            "?month=10000-01",
            "?month=2026-02&month=2026-03")) {
      assertProblem(send(BASE + query, EMPLOYEE_A, null), 400, "invalid_request");
    }
    assertThat(rowsFor("2026-02-01")).isZero();
  }

  @Test
  void usesTokyoDatesAcrossLeapDayAndReturnsOnlyTheRequestedMonth() throws Exception {
    clock.set("2028-02-28T14:59:59Z");
    assertThat(send(BASE, EMPLOYEE_A, issuedQr).statusCode()).isEqualTo(201);

    clock.set("2028-02-29T14:59:59.999999900Z");
    var first = send(BASE, EMPLOYEE_A, issuedQr);
    assertThat(first.statusCode()).isEqualTo(201);
    assertThat(body(first).path("date").stringValue()).isEqualTo("2028-02-29");
    assertThat(body(first).path("checkedAt").stringValue())
        .isEqualTo("2028-02-29T14:59:59.999999Z");
    var beforeMidnight = body(send(TODAY, EMPLOYEE_A, null));
    assertThat(beforeMidnight.path("date").stringValue()).isEqualTo("2028-02-29");
    assertThat(beforeMidnight.path("status").stringValue()).isEqualTo("checked_in");

    clock.set("2028-02-29T15:00:00Z");
    var atMidnight = body(send(TODAY, EMPLOYEE_A, null));
    assertThat(atMidnight.path("date").stringValue()).isEqualTo("2028-03-01");
    assertThat(atMidnight.path("status").stringValue()).isEqualTo("not_yet");
    var second = send(BASE, EMPLOYEE_A, issuedQr);
    assertThat(second.statusCode()).isEqualTo(201);
    assertThat(body(second).path("date").stringValue()).isEqualTo("2028-03-01");

    var february = body(send(BASE + "?month=2028-02", EMPLOYEE_A, null));
    assertThat(february.path("month").stringValue()).isEqualTo("2028-02");
    assertThat(february.path("items").size()).isEqualTo(2);
    assertThat(february.path("items").get(0)).isEqualTo(body(first));
    assertThat(february.path("items").get(1).path("date").stringValue()).isEqualTo("2028-02-28");
    var march = body(send(BASE + "?month=2028-03", EMPLOYEE_A, null)).path("items");
    assertThat(march.size()).isEqualTo(1);
    assertThat(march.get(0)).isEqualTo(body(second));
  }

  @Test
  void returnsTheFirstPunchTimeOnSequentialRetry() throws Exception {
    clock.set("2026-03-05T01:00:00Z");
    var first = send(BASE, EMPLOYEE_A, issuedQr);
    assertThat(first.statusCode()).isEqualTo(201);
    clock.set("2026-03-05T03:00:00Z");
    var retry = send(BASE, EMPLOYEE_A, issuedQr);
    assertThat(retry.statusCode()).isEqualTo(200);
    assertThat(body(retry)).isEqualTo(body(first));
    assertThat(rowsFor("2026-03-05")).isEqualTo(1);
    assertThat(storedTime("2026-03-05")).isEqualTo(Instant.parse("2026-03-05T01:00:00Z"));
  }

  @Test
  void concurrentRequestsWaitInPostgresButCreateOnlyOnePunch() throws Exception {
    Instant firstCandidate = Instant.parse("2026-04-22T02:03:04.123456Z");
    clock.advanceByMicrosecondsFrom(firstCandidate);
    int requestCount = 8;
    var clientsReady = new CountDownLatch(requestCount);
    var start = new CountDownLatch(1);
    List<Future<HttpResponse<String>>> pending = new ArrayList<>();

    try (var workers = Executors.newFixedThreadPool(requestCount);
        var blocker = openDirectConnection();
        var observer = openDirectConnection()) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.createStatement()) {
        // Force the HTTP requests to overlap at INSERT, without changing application code.
        statement.execute("LOCK TABLE attendance_check_ins IN SHARE MODE");
      }

      try {
        for (int index = 0; index < requestCount; index++) {
          pending.add(
              workers.submit(
                  () -> {
                    clientsReady.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) {
                      throw new IllegalStateException("The request start barrier did not open.");
                    }
                    return send(BASE, EMPLOYEE_A, issuedQr);
                  }));
        }
        assertThat(clientsReady.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        awaitWaitingStatements(observer, "INSERT INTO attendance_check_ins%");
        blocker.commit();
      } finally {
        start.countDown();
      }

      List<HttpResponse<String>> responses = new ArrayList<>();
      for (var request : pending) {
        responses.add(request.get(10, TimeUnit.SECONDS));
      }
      var created = responses.stream().filter(response -> response.statusCode() == 201).toList();
      assertThat(created).hasSize(1);
      assertThat(responses)
          .filteredOn(response -> response.statusCode() == 200)
          .hasSize(requestCount - 1);
      var original = body(created.getFirst());
      assertThat(original.path("date").stringValue()).isEqualTo("2026-04-22");
      Instant originalTime = Instant.parse(original.path("checkedAt").stringValue());
      assertThat(originalTime)
          .isBetween(firstCandidate, firstCandidate.plusNanos((requestCount - 1L) * 1_000));
      for (var response : responses) {
        assertThat(body(response)).isEqualTo(original);
      }
      assertThat(rowsFor("2026-04-22")).isEqualTo(1);
      assertThat(storedTime("2026-04-22")).isEqualTo(originalTime);
    }
  }

  @Test
  void databaseRejectsDuplicateEmployeeDateAndMismatchedTokyoDate() throws Exception {
    clock.set("2026-05-19T00:00:00Z");
    assertThat(send(BASE, EMPLOYEE_A, issuedQr).statusCode()).isEqualTo(201);
    assertThatThrownBy(
            () ->
                jdbc.sql(
                        """
                        INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)
                        SELECT employee_id, attendance_date, checked_at
                        FROM attendance_check_ins WHERE attendance_date = DATE '2026-05-19'
                        """)
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.sql(
                        """
                        INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)
                        VALUES (:id, DATE '2026-05-18', TIMESTAMPTZ '2026-05-19 00:00:00+00')
                        """)
                    .param("id", UUID.randomUUID())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(rowsFor("2026-05-19")).isEqualTo(1);
  }

  private long rowsFor(String date) {
    return jdbc.sql("SELECT count(*) FROM attendance_check_ins WHERE attendance_date = :date")
        .param("date", LocalDate.parse(date))
        .query(Long.class)
        .single();
  }

  private Instant storedTime(String date) {
    return jdbc.sql("SELECT checked_at FROM attendance_check_ins WHERE attendance_date = :date")
        .param("date", LocalDate.parse(date))
        .query(OffsetDateTime.class)
        .single()
        .toInstant();
  }
}
