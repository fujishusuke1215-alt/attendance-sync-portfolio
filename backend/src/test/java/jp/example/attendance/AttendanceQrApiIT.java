package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class AttendanceQrApiIT extends PostgresApiTestSupport {
  private static final String ROTATE = QR_PATH + "/rotate";
  private static final String QR_AUDIT = QR_PATH + "/audit";
  private static final String QR_SELECT =
      "SELECT revision, nonce, issued_at FROM attendance_qr WHERE singleton";

  @Test
  void onlyAnActiveAdministratorCanReadOrChangeAnUnissuedQr() throws Exception {
    assertUnauthorized(send(QR_PATH, null, null));
    assertUnauthorized(send(QR_PATH, null, null, "POST"));
    assertUnauthorized(send(ROTATE, null, revision("1")));
    assertUnauthorized(send(QR_AUDIT, null, null));

    assertThat(current(SCOPED_ADMIN).isNull()).isTrue();
    assertThat(current(ADMIN).isNull()).isTrue();
    assertThat(audit().size()).isZero();
    assertThat(storedRevision()).isZero();
    assertProblem(send(BASE, EMPLOYEE_A, qrBody(QR_TOKEN)), 410, "invalid_qr");

    for (var employee : List.of(EMPLOYEE_A, MANAGER)) {
      assertProblem(send(QR_PATH, employee, null), 403, "access_denied");
      assertProblem(send(QR_PATH, employee, null, "POST"), 403, "access_denied");
      assertProblem(send(ROTATE, employee, revision("1")), 403, "access_denied");
      assertProblem(send(QR_AUDIT, employee, null), 403, "access_denied");
    }
    jdbc.sql("UPDATE employees SET active = false WHERE id = CAST(:id AS uuid)")
        .param("id", SCOPED_ADMIN_ID)
        .update();
    assertProblem(send(QR_PATH, SCOPED_ADMIN, null), 403, "access_denied");
    assertProblem(send(QR_PATH, SCOPED_ADMIN, null, "POST"), 403, "access_denied");
    assertThat(storedRevision()).isZero();
    assertThat(audit().size()).isEqualTo(5);
    audit()
        .forEach(
            entry -> {
              assertThat(entry.path("outcome").stringValue()).isEqualTo("denied");
              assertThat(entry.path("revision").isNull()).isTrue();
              assertThat(entry.path("occurredAt").stringValue()).isNotBlank();
            });
  }

  @Test
  void rotatesAndRejectsTheOldQrEvenWhenTheEmployeeHasAlreadyPunched() throws Exception {
    clock.set("2026-12-01T01:02:03Z");
    String first = issueQrToken();
    assertThat(current(SCOPED_ADMIN).path("token").stringValue()).isEqualTo(first);
    assertThat(current(ADMIN).path("revision").stringValue()).isEqualTo("1");
    assertThat(audit().size()).isEqualTo(1);
    assertProblem(send(QR_PATH, ADMIN, null, "POST"), 409, "qr_state_changed");
    assertProblem(send(ROTATE, ADMIN, "{\"expectedRevision\":1}"), 400, "invalid_request");
    var original = send(BASE, EMPLOYEE_A, qrBody(first));
    assertThat(original.statusCode()).isEqualTo(201);

    var update = send(ROTATE, SCOPED_ADMIN, revision("1"));
    assertThat(update.statusCode()).isEqualTo(200);
    var updated = body(update).path("current");
    assertThat(updated.path("revision").stringValue()).isEqualTo("2");
    String replacement = updated.path("token").stringValue();
    assertThat(replacement).hasSize(22).isNotEqualTo(first);
    assertProblem(send(ROTATE, ADMIN, revision("1")), 409, "qr_state_changed");
    assertProblem(send(BASE, EMPLOYEE_A, qrBody(first)), 410, "invalid_qr");
    assertProblem(send(BASE, EMPLOYEE_B, qrBody(first)), 410, "invalid_qr");

    clock.set("2026-12-01T02:00:00Z");
    var replay = send(BASE, EMPLOYEE_A, qrBody(replacement));
    assertThat(replay.statusCode()).isEqualTo(200);
    assertThat(body(replay)).isEqualTo(body(original));
    assertThat(send(BASE, EMPLOYEE_B, qrBody(replacement)).statusCode()).isEqualTo(201);

    clock.set("2026-12-02T01:00:00Z");
    assertThat(send(BASE, EMPLOYEE_A, qrBody(replacement)).statusCode()).isEqualTo(201);
    var entries = audit();
    assertThat(entries.size()).isEqualTo(4);
    assertThat(entries.get(1).path("actorId").stringValue()).isEqualTo(SCOPED_ADMIN_ID);
    assertThat(entries.get(1).path("action").stringValue()).isEqualTo("rotate");
    assertThat(entries.get(1).path("outcome").stringValue()).isEqualTo("changed");
    assertThat(entries.get(1).path("revision").stringValue()).isEqualTo("2");
    assertThat(entries.toString()).doesNotContain(first, replacement, ADMIN, SCOPED_ADMIN, "nonce");
  }

  @Test
  void concurrentIssueAndRotateEachAcceptOnlyOneRequestForTheSameRevision() throws Exception {
    assertConcurrentChange(QR_PATH, null, 201);
    assertThat(storedRevision()).isEqualTo(1);
    assertConcurrentChange(ROTATE, revision("1"), 200);
    assertThat(storedRevision()).isEqualTo(2);
    assertThat(jdbc.sql("SELECT COUNT(*) FROM attendance_qr").query(Long.class).single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT COUNT(*) FROM attendance_qr_audit WHERE outcome = 'changed'")
                .query(Long.class)
                .single())
        .isEqualTo(2);
  }

  @Test
  void rotationThatCommitsFirstBlocksAnOldQrBeforeAnyPunchIsSaved() throws Exception {
    String first = issueQrToken();
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, "LOCK TABLE attendance_qr_audit IN SHARE MODE");
      var update = pool.submit(() -> send(ROTATE, ADMIN, revision("1")));
      HttpResponse<String> old;
      try {
        awaitWaitingStatements(observer, "INSERT INTO attendance_qr_audit%", 1);
        var punch = pool.submit(() -> send(BASE, EMPLOYEE_A, qrBody(first)));
        awaitWaitingStatements(observer, QR_SELECT + " FOR SHARE%", 1);
        blocker.commit();
        old = punch.get(10, TimeUnit.SECONDS);
      } finally {
        if (!blocker.getAutoCommit()) blocker.rollback();
      }
      assertThat(update.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
      assertProblem(old, 410, "invalid_qr");
      assertThat(punchCount()).isZero();
      assertThat(
              send(BASE, EMPLOYEE_A, qrBody(current(ADMIN).path("token").stringValue()))
                  .statusCode())
          .isEqualTo(201);
    }
  }

  @Test
  void punchThatHasValidatedFirstCommitsBeforeTheRotationCanFinish() throws Exception {
    String first = issueQrToken();
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, "LOCK TABLE attendance_check_ins IN SHARE MODE");
      var punch = pool.submit(() -> send(BASE, EMPLOYEE_A, qrBody(first)));
      HttpResponse<String> update;
      try {
        awaitWaitingStatements(observer, "INSERT INTO attendance_check_ins%", 1);
        var rotate = pool.submit(() -> send(ROTATE, ADMIN, revision("1")));
        awaitWaitingStatements(observer, QR_SELECT + " FOR UPDATE%", 1);
        assertThat(storedRevision()).isEqualTo(1);
        blocker.commit();
        update = rotate.get(10, TimeUnit.SECONDS);
      } finally {
        if (!blocker.getAutoCommit()) blocker.rollback();
      }
      assertThat(update.statusCode()).isEqualTo(200);
      var created = punch.get(10, TimeUnit.SECONDS);
      assertThat(created.statusCode()).isEqualTo(201);
      assertThat(punchCount()).isEqualTo(1);
      assertProblem(send(BASE, EMPLOYEE_A, qrBody(first)), 410, "invalid_qr");
      var retry =
          send(BASE, EMPLOYEE_A, qrBody(body(update).path("current").path("token").stringValue()));
      assertThat(retry.statusCode()).isEqualTo(200);
      assertThat(body(retry)).isEqualTo(body(created));
    }
  }

  @Test
  void failedAuditInsertRollsBackTheRotation() throws Exception {
    String first = issueQrToken();
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "ALTER TABLE attendance_qr_audit ADD CONSTRAINT reject_qr_change CHECK (action <> 'rotate') NOT VALID");
      try {
        assertProblem(send(ROTATE, ADMIN, revision("1")), 500, "storage_error");
      } finally {
        statement.executeUpdate("ALTER TABLE attendance_qr_audit DROP CONSTRAINT reject_qr_change");
      }
    }
    assertThat(storedRevision()).isEqualTo(1);
    assertThat(current(ADMIN).path("token").stringValue()).isEqualTo(first);
    assertThat(audit().size()).isEqualTo(1);
    assertThat(send(BASE, EMPLOYEE_A, qrBody(first)).statusCode()).isEqualTo(201);
  }

  private void assertConcurrentChange(String path, String payload, int success) throws Exception {
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newFixedThreadPool(2)) {
      lock(blocker, QR_SELECT + " FOR UPDATE");
      var a = pool.submit(() -> send(path, ADMIN, payload, "POST"));
      var b = pool.submit(() -> send(path, SCOPED_ADMIN, payload, "POST"));
      try {
        awaitWaitingStatements(observer, QR_SELECT + " FOR UPDATE%");
      } finally {
        blocker.commit();
      }
      assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
          .extracting(HttpResponse::statusCode)
          .containsExactlyInAnyOrder(success, 409);
    }
  }

  private static void lock(Connection blocker, String sql) throws Exception {
    blocker.setAutoCommit(false);
    try (var statement = blocker.createStatement()) {
      statement.execute(sql);
    }
  }

  private JsonNode current(String bearer) throws Exception {
    var result = send(QR_PATH, bearer, null);
    assertThat(result.statusCode()).isEqualTo(200);
    return body(result).path("current");
  }

  private JsonNode audit() throws Exception {
    var result = send(QR_AUDIT, ADMIN, null);
    assertThat(result.statusCode()).isEqualTo(200);
    return body(result).path("entries");
  }

  private long storedRevision() {
    return jdbc.sql("SELECT revision FROM attendance_qr").query(Long.class).single();
  }

  private long punchCount() {
    return jdbc.sql("SELECT COUNT(*) FROM attendance_check_ins").query(Long.class).single();
  }

  private static String revision(String value) {
    return "{\"expectedRevision\":\"" + value + "\"}";
  }
}
