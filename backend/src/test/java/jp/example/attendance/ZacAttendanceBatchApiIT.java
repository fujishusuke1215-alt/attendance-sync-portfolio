package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import jp.example.attendance.organization.OrganizationSnapshot;
import jp.example.attendance.organization.OrganizationSnapshot.Department;
import jp.example.attendance.organization.OrganizationSnapshot.Employee;
import jp.example.attendance.organization.OrganizationSyncService;
import jp.example.attendance.zacbatch.ZacAttendanceBatchResult;
import jp.example.attendance.zacbatch.ZacAttendanceBatchService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles({"dev", "zac-mock"})
class ZacAttendanceBatchApiIT extends PostgresApiTestSupport {
  private static final LocalMockZac MOCK_ZAC = LocalMockZac.start();
  private static final UUID ADMIN_UUID = UUID.fromString(ADMIN_ID);
  private static final String SNAPSHOT_LOCK = "SELECT pg_advisory_xact_lock(%182845)%";

  @Autowired ZacAttendanceBatchService batch;
  @Autowired OrganizationSyncService synchronizer;

  @DynamicPropertySource
  static void localMockZacEndpoint(DynamicPropertyRegistry registry) {
    registry.add("attendance.zac-mock.base-url", MOCK_ZAC::baseUrl);
  }

  @AfterAll
  static void stopLocalMockZac() {
    MOCK_ZAC.close();
  }

  @AfterEach
  void resetMock() {
    MOCK_ZAC.reset();
  }

  @Test
  void sendsEachJstDateWithItsOwnFirstTimestampAcrossNewYear() throws Exception {
    String qr = issueQrToken();
    clock.set("2026-12-31T14:59:59.999999Z");
    assertThat(send(BASE, ZAC_PENDING, qrBody(qr)).statusCode()).isEqualTo(201);
    clock.set("2026-12-31T15:00:00Z");
    assertThat(send(BASE, ZAC_PENDING, qrBody(qr)).statusCode()).isEqualTo(201);
    clock.set("2026-12-31T15:00:03Z");
    assertThat(send(BASE, ZAC_PENDING, qrBody(qr)).statusCode()).isEqualTo(200);
    assertThat(batch.runOnce().waitingForMemberCode()).isEqualTo(2);
    assertThat(syncStateCount()).isZero();
    assertThat(
            synchronizer.synchronize(ADMIN_UUID, snapshotWithNewHire()).externalIdentitiesLinked())
        .isOne();
    assertThat(batch.runOnce().succeeded()).isEqualTo(2);
    var entries = MOCK_ZAC.requests().getFirst().path("entries");
    assertThat(entries.size()).isEqualTo(2);
    assertThat(entries.get(0).path("checkedAtJst").stringValue())
        .isEqualTo("2026-12-31T23:59:59.999999+09:00");
    assertThat(entries.get(1).path("checkedAtJst").stringValue())
        .isEqualTo("2027-01-01T00:00:00+09:00");
    assertThat(batch.runOnce().submitted()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isOne();
  }

  @Test
  void keepsUnlinkedPunchesThenSendsTheHistoricalAndCurrentRowsTogetherAfterSync()
      throws Exception {
    String qr = issueQrToken();
    clock.set("2026-01-31T01:23:45Z");
    assertThat(send(BASE, ZAC_PENDING, qrBody(qr)).statusCode()).isEqualTo(201);

    ZacAttendanceBatchResult waiting = batch.runOnce();
    assertThat(waiting.outcome()).isEqualTo("completed");
    assertThat(waiting.waitingForMemberCode()).isEqualTo(1);
    assertThat(waiting.selected()).isZero();
    assertThat(waiting.submitted()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isZero();
    assertThat(syncStateCount()).isZero();

    clock.set("2026-02-01T00:01:15Z");
    var sync = synchronizer.synchronize(ADMIN_UUID, snapshotWithNewHire());
    assertThat(sync.outcome()).isEqualTo("completed");
    assertThat(sync.externalIdentitiesLinked()).isEqualTo(1);
    assertThat(send(BASE, ZAC_PENDING, qrBody(qr)).statusCode()).isEqualTo(201);

    ZacAttendanceBatchResult sent = batch.runOnce();
    assertThat(sent.selected()).isEqualTo(2);
    assertThat(sent.submitted()).isEqualTo(2);
    assertThat(sent.succeeded()).isEqualTo(2);
    assertThat(sent.waitingForMemberCode()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(1);
    JsonNode request = MOCK_ZAC.requests().getFirst();
    assertThat(request.path("contract").stringValue()).isEqualTo("attendance-sync-demo/v1");
    assertThat(request.path("batchKind").stringValue()).isEqualTo("FICTIONAL_OFFICE_CHECK_INS");
    assertThat(request.path("entries").size()).isEqualTo(2);
    assertThat(request.path("entries").get(0).path("employeeCode").stringValue())
        .isEqualTo("DEMO-010");
    assertThat(request.path("entries").get(0).path("checkedAtJst").stringValue())
        .isEqualTo("2026-01-31T10:23:45+09:00");
    assertThat(request.path("entries").get(0).path("entryKind").stringValue())
        .isEqualTo("OFFICE_CHECK_IN");
    assertThat(request.path("entries").get(1).path("employeeCode").stringValue())
        .isEqualTo("DEMO-010");
    assertThat(request.path("entries").get(1).path("checkedAtJst").stringValue())
        .isEqualTo("2026-02-01T09:01:15+09:00");
    assertThat(request.toString()).doesNotContain("@example.invalid", ZAC_PENDING);
    assertThat(syncState("DEMO-010", LocalDate.parse("2026-01-31"))).isEqualTo("succeeded");
    assertThat(syncState("DEMO-010", LocalDate.parse("2026-02-01"))).isEqualTo("succeeded");
    assertThat(syncAttemptCount("DEMO-010", LocalDate.parse("2026-01-31"))).isEqualTo(1);
  }

  @Test
  void doesNotCountHandledUncodedSamplesAsWaitingForEmployeeCode() throws Exception {
    String qr = issueQrToken();
    var handledDate = LocalDate.parse("2026-01-12");
    var handledEmployee = UUID.fromString("00000000-0000-4000-8000-000000000010");
    jdbc.sql(
            "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                + "VALUES (:employee, :date, :checkedAt)")
        .param("employee", handledEmployee)
        .param("date", handledDate)
        .param("checkedAt", OffsetDateTime.parse("2026-01-12T01:00:00Z"))
        .update();
    jdbc.sql(
            "INSERT INTO zac_attendance_sync_state "
                + "(employee_id, attendance_date, state, attempt_count, last_result_category) "
                + "VALUES (:employee, :date, 'succeeded', 0, 'succeeded')")
        .param("employee", handledEmployee)
        .param("date", handledDate)
        .update();

    punch(ZAC_PENDING, qr, "2026-01-12T02:00:00Z");
    var result = batch.runOnce();

    assertThat(result.waitingForMemberCode()).isEqualTo(1);
    assertThat(result.selected()).isZero();
    assertThat(result.submitted()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isZero();
  }

  @Test
  void partialSuccessDoesNotResendSuccessfulRows() throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-03T01:00:00Z");
    punch(EMPLOYEE_B, qr, "2026-01-03T02:00:00Z");
    MOCK_ZAC.mode(LocalMockZac.Mode.PARTIAL);

    ZacAttendanceBatchResult first = batch.runOnce();
    assertThat(first.submitted()).isEqualTo(2);
    assertThat(first.succeeded()).isEqualTo(1);
    assertThat(first.retryableFailures()).isEqualTo(1);
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-03"))).isEqualTo("succeeded");
    assertThat(syncState("DEMO-002", LocalDate.parse("2026-01-03"))).isEqualTo("retryable_failure");

    MOCK_ZAC.mode(LocalMockZac.Mode.SUCCESS);
    ZacAttendanceBatchResult second = batch.runOnce();
    assertThat(second.selected()).isEqualTo(1);
    assertThat(second.succeeded()).isEqualTo(1);
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(2);
    assertThat(MOCK_ZAC.requests().get(1).path("entries").size()).isEqualTo(1);
    assertThat(MOCK_ZAC.requests().get(1).path("entries").get(0).path("employeeCode").stringValue())
        .isEqualTo("DEMO-002");
  }

  @Test
  void alreadyRecordedIsTerminalAndDistinctFromSuccess() throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-04T01:00:00Z");
    MOCK_ZAC.mode(LocalMockZac.Mode.ALREADY_RECORDED);

    ZacAttendanceBatchResult result = batch.runOnce();
    assertThat(result.succeeded()).isZero();
    assertThat(result.alreadyRecorded()).isEqualTo(1);
    assertThat(result.retryableFailures()).isZero();
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-04"))).isEqualTo("already_recorded");

    batch.runOnce();
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(1);
  }

  @Test
  void explicitRowFailuresRetryFiveTimesThenStop() throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-05T01:00:00Z");
    MOCK_ZAC.mode(LocalMockZac.Mode.FAILURE);

    for (int attempt = 1; attempt <= 5; attempt++) {
      ZacAttendanceBatchResult result = batch.runOnce();
      assertThat(result.submitted()).isEqualTo(1);
      if (attempt < 5) assertThat(result.retryableFailures()).isEqualTo(1);
      else assertThat(result.retryExhausted()).isEqualTo(1);
      assertThat(syncAttemptCount("DEMO-001", LocalDate.parse("2026-01-05"))).isEqualTo(attempt);
    }
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-05"))).isEqualTo("retry_exhausted");
    ZacAttendanceBatchResult stopped = batch.runOnce();
    assertThat(stopped.selected()).isZero();
    assertThat(stopped.submitted()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(5);
  }

  @Test
  void missingOrUnrecognizedResponseIsRecordedAsUnknownAndNeverAutomaticallyRetried()
      throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-06T01:00:00Z");
    MOCK_ZAC.mode(LocalMockZac.Mode.DROP_RESPONSE);

    ZacAttendanceBatchResult result = batch.runOnce();
    assertThat(result.succeeded()).isZero();
    assertThat(result.outcomeUnknown()).isEqualTo(1);
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-06"))).isEqualTo("outcome_unknown");
    batch.runOnce();
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(1);

    MOCK_ZAC.reset();
    punch(EMPLOYEE_B, qr, "2026-01-06T02:00:00Z");
    MOCK_ZAC.mode(LocalMockZac.Mode.INVALID_RESPONSE);
    ZacAttendanceBatchResult malformed = batch.runOnce();
    assertThat(malformed.outcomeUnknown()).isEqualTo(1);
    assertThat(syncState("DEMO-002", LocalDate.parse("2026-01-06"))).isEqualTo("outcome_unknown");
  }

  @Test
  void concurrentBatchStartDoesNotSubmitTheSameRowTwice() throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-07T01:00:00Z");
    MOCK_ZAC.blockNextRequest();

    try (var executor = Executors.newFixedThreadPool(2)) {
      var first = executor.submit(batch::runOnce);
      assertThat(MOCK_ZAC.awaitRequest(DurationHolder.FIVE_SECONDS)).isTrue();
      ZacAttendanceBatchResult second = batch.runOnce();
      assertThat(second.outcome()).isEqualTo("already_running");
      MOCK_ZAC.releaseBlockedRequest();
      assertThat(first.get(10, TimeUnit.SECONDS).succeeded()).isEqualTo(1);
    }
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(1);
    assertThat(itemCount()).isEqualTo(1);
  }

  @Test
  void aPunchArrivingAfterTheTenOclockSnapshotWaitsForTheNextRun() throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-08T01:00:00Z");
    MOCK_ZAC.blockNextRequest();

    try (var executor = Executors.newSingleThreadExecutor()) {
      var first = executor.submit(batch::runOnce);
      assertThat(MOCK_ZAC.awaitRequest(DurationHolder.FIVE_SECONDS)).isTrue();
      clock.set("2026-01-08T01:15:00Z");
      punch(EMPLOYEE_B, qr, "2026-01-08T01:15:00Z");
      MOCK_ZAC.releaseBlockedRequest();
      assertThat(first.get(10, TimeUnit.SECONDS).succeeded()).isEqualTo(1);
    }

    assertThat(MOCK_ZAC.requests().getFirst().path("entries").size()).isEqualTo(1);
    ZacAttendanceBatchResult next = batch.runOnce();
    assertThat(next.submitted()).isEqualTo(1);
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(2);
    assertThat(MOCK_ZAC.requests().get(1).path("entries").get(0).path("employeeCode").stringValue())
        .isEqualTo("DEMO-002");
  }

  @Test
  void mergingAnEarlierHeldPunchInvalidatesTheOldPayloadStateWithoutOverwritingZac()
      throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-09T01:00:00Z");
    assertThat(batch.runOnce().succeeded()).isEqualTo(1);

    punch(ZAC_PENDING, qr, "2026-01-09T00:00:00Z");
    synchronizer.synchronize(ADMIN_UUID, snapshotWithEmailForEmployeeA());
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-09"))).isEqualTo("pending");

    MOCK_ZAC.mode(LocalMockZac.Mode.ALREADY_RECORDED);
    ZacAttendanceBatchResult result = batch.runOnce();
    assertThat(result.alreadyRecorded()).isEqualTo(1);
    assertThat(MOCK_ZAC.requests().get(1).path("entries").get(0).path("checkedAtJst").stringValue())
        .isEqualTo("2026-01-09T09:00:00+09:00");
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-09"))).isEqualTo("already_recorded");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM attendance_check_ins WHERE attendance_date = '2026-01-09'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @ParameterizedTest
  @CsvSource({"SUCCESS,succeeded", "ALREADY_RECORDED,already_recorded"})
  void earlierPunchAfterFifthAttemptKeepsTheFinalResultAndAllowsOtherDeliveries(
      LocalMockZac.Mode fifthResponse, String finalState) throws Exception {
    String qr = issueQrToken();
    LocalDate day = LocalDate.parse("2026-01-10");
    punch(EMPLOYEE_A, qr, "2026-01-10T01:00:00Z");
    MOCK_ZAC.mode(LocalMockZac.Mode.FAILURE);
    for (int attempt = 1; attempt <= 4; attempt++) {
      assertThat(batch.runOnce().retryableFailures()).isEqualTo(1);
    }
    MOCK_ZAC.mode(fifthResponse);
    assertThat(batch.runOnce().submitted()).isEqualTo(1);
    assertThat(syncState("DEMO-001", day)).isEqualTo(finalState);

    punch(ZAC_PENDING, qr, "2026-01-10T00:00:00Z");
    var sync = synchronizer.synchronize(ADMIN_UUID, snapshotWithEmailForEmployeeA());
    assertThat(sync.duplicateCheckInsMerged()).isEqualTo(1);
    assertThat(body(send(TODAY, EMPLOYEE_A, null)).path("checkedAt").stringValue())
        .isEqualTo("2026-01-10T00:00:00Z");
    assertThat(syncState("DEMO-001", day)).isEqualTo(finalState);
    assertThat(syncAttemptCount("DEMO-001", day)).isEqualTo(5);

    punch(EMPLOYEE_B, qr, "2026-01-10T02:00:00Z");
    MOCK_ZAC.mode(LocalMockZac.Mode.SUCCESS);
    assertThat(batch.runOnce().succeeded()).isEqualTo(1);
    assertThat(syncState("DEMO-002", day)).isEqualTo("succeeded");
    assertThat(batch.runOnce().selected()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(6);
  }

  @Test
  void legacyPendingRowAtTheAttemptLimitDoesNotBlockOtherEmployees() throws Exception {
    String qr = issueQrToken();
    punch(EMPLOYEE_A, qr, "2026-01-11T00:00:00Z");
    jdbc.sql(
            """
            INSERT INTO zac_attendance_sync_state
                (employee_id, attendance_date, state, attempt_count, last_result_category)
            SELECT employee_id, attendance_date, 'pending', 5, 'snapshot_changed'
            FROM attendance_check_ins
            """)
        .update();
    punch(EMPLOYEE_B, qr, "2026-01-11T01:00:00Z");

    var result = batch.runOnce();
    assertThat(result.selected()).isEqualTo(1);
    assertThat(result.succeeded()).isEqualTo(1);
    assertThat(syncState("DEMO-002", LocalDate.parse("2026-01-11"))).isEqualTo("succeeded");
    assertThat(batch.runOnce().selected()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(1);
  }

  @Test
  void aFailureAfterTheMockReceivesARequestIsNotPermissionToSendAgain() throws Exception {
    var date = LocalDate.parse("2026-01-08");
    punch(EMPLOYEE_A, issueQrToken(), "2026-01-08T01:00:00Z");
    jdbc.sql(
            "ALTER TABLE zac_attendance_sync_items ADD CONSTRAINT test_result_failure "
                + "CHECK (outcome <> 'succeeded')")
        .update();
    try {
      assertThatThrownBy(batch::runOnce).isInstanceOf(DataIntegrityViolationException.class);
    } finally {
      jdbc.sql("ALTER TABLE zac_attendance_sync_items DROP CONSTRAINT test_result_failure")
          .update();
    }
    // The receiver saw the request, but the attempt and submission counters rolled back.
    assertThat(MOCK_ZAC.requestCount()).isOne();
    assertThat(syncState("DEMO-001", date)).isEqualTo("claimed");
    assertThat(syncAttemptCount("DEMO-001", date)).isZero();
    assertThat(batch.runOnce().submitted()).isZero();
    assertThat(syncState("DEMO-001", date)).isEqualTo("outcome_unknown");
    assertThat(syncAttemptCount("DEMO-001", date)).isZero();
    assertThat(
            jdbc.sql(
                    """
                    SELECT run.outcome_unknown_count FROM zac_attendance_sync_runs run
                    JOIN zac_attendance_sync_items item ON item.run_id = run.id
                    WHERE run.status = 'outcome_unknown' AND run.claimed_count = 1
                      AND run.submitted_count = 0 AND item.outcome = 'outcome_unknown'
                      AND item.result_category = 'interrupted' AND item.completed_at IS NOT NULL
                    """)
                .query(Integer.class)
                .single())
        .isOne();
    assertThat(batch.runOnce().selected()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isOne();
  }

  @Test
  void rosterMergeBetweenClaimAndDeliveryDefersOnlyTheChangedPunch() throws Exception {
    var qr = issueQrToken();
    punch(EMPLOYEE_B, qr, "2026-01-08T00:00:00Z");
    punch(EMPLOYEE_A, qr, "2026-01-09T01:00:00Z");
    punch(ZAC_PENDING, qr, "2026-01-09T00:00:00Z");
    try (var pool = Executors.newFixedThreadPool(2);
        var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var statement = blocker.createStatement()) {
      // Queue roster sync behind the claim, then let it hold the snapshot before delivery.
      blocker.setAutoCommit(false);
      statement.execute("LOCK TABLE departments IN SHARE MODE");
      var releaseClaim = blocker.setSavepoint();
      statement.execute("LOCK TABLE zac_attendance_sync_runs IN SHARE MODE");
      var delivery = pool.submit(batch::runOnce);
      awaitWaitingStatements(observer, "UPDATE zac_attendance_sync_runs run SET status%", 1);
      var sync =
          pool.submit(() -> synchronizer.synchronize(ADMIN_UUID, snapshotWithEmailForEmployeeA()));
      awaitWaitingStatements(observer, SNAPSHOT_LOCK, 1);
      blocker.rollback(releaseClaim);
      awaitWaitingStatements(observer, "INSERT INTO departments%", 1);
      awaitWaitingStatements(observer, SNAPSHOT_LOCK, 1);
      // Neither delivery nor sync should have taken employee or check-in locks yet.
      statement.execute("SELECT id FROM employees FOR UPDATE NOWAIT");
      statement.execute("SELECT employee_id FROM attendance_check_ins FOR UPDATE NOWAIT");
      blocker.rollback();
      assertThat(sync.get(10, TimeUnit.SECONDS).duplicateCheckInsMerged()).isOne();
      var result = delivery.get(10, TimeUnit.SECONDS);
      assertThat(result.selected()).isEqualTo(2);
      assertThat(result.notSubmitted()).isOne();
      assertThat(result.submitted()).isOne();
      assertThat(result.succeeded()).isOne();
    }
    assertThat(MOCK_ZAC.requestCount()).isOne();
    assertThat(
            MOCK_ZAC
                .requests()
                .getFirst()
                .path("entries")
                .get(0)
                .path("employeeCode")
                .stringValue())
        .isEqualTo("DEMO-002");
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-09"))).isEqualTo("pending");
    assertThat(syncAttemptCount("DEMO-001", LocalDate.parse("2026-01-09"))).isZero();
    assertThat(syncState("DEMO-002", LocalDate.parse("2026-01-08"))).isEqualTo("succeeded");
    assertThat(batch.runOnce().succeeded()).isOne();
    assertThat(
            MOCK_ZAC.requests().getLast().path("entries").get(0).path("checkedAtJst").stringValue())
        .isEqualTo("2026-01-09T09:00:00+09:00");
    assertThat(batch.runOnce().selected()).isZero();
    assertThat(MOCK_ZAC.requestCount()).isEqualTo(2);
  }

  @Test
  void syncWaitsForTheDeliveryTransactionBeforeMergingAnEarlierPunch() throws Exception {
    var qr = issueQrToken();
    punch(EMPLOYEE_B, qr, "2026-01-08T00:00:00Z");
    punch(EMPLOYEE_A, qr, "2026-01-09T01:00:00Z");
    punch(ZAC_PENDING, qr, "2026-01-09T00:00:00Z");
    MOCK_ZAC.blockNextRequest();
    try (var pool = Executors.newFixedThreadPool(2);
        var observer = openDirectConnection()) {
      var delivery = pool.submit(batch::runOnce);
      assertThat(MOCK_ZAC.awaitRequest(DurationHolder.FIVE_SECONDS)).isTrue();
      var sync =
          pool.submit(() -> synchronizer.synchronize(ADMIN_UUID, snapshotWithEmailForEmployeeA()));
      try {
        awaitWaitingStatements(observer, SNAPSHOT_LOCK, 1);
      } finally {
        MOCK_ZAC.releaseBlockedRequest();
      }
      assertThat(delivery.get(10, TimeUnit.SECONDS).succeeded()).isEqualTo(2);
      assertThat(sync.get(10, TimeUnit.SECONDS).duplicateCheckInsMerged()).isOne();
    }
    assertThat(MOCK_ZAC.requestCount()).isOne();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM zac_attendance_sync_state WHERE claimed_run_id IS NOT NULL")
                .query(Integer.class)
                .single())
        .isZero();
    assertThat(syncState("DEMO-001", LocalDate.parse("2026-01-09"))).isEqualTo("pending");
    assertThat(syncState("DEMO-002", LocalDate.parse("2026-01-08"))).isEqualTo("succeeded");
    MOCK_ZAC.mode(LocalMockZac.Mode.ALREADY_RECORDED);
    assertThat(batch.runOnce().alreadyRecorded()).isOne();
    assertThat(
            MOCK_ZAC.requests().getLast().path("entries").get(0).path("checkedAtJst").stringValue())
        .isEqualTo("2026-01-09T09:00:00+09:00");
    assertThat(batch.runOnce().submitted()).isZero();
  }

  private void punch(String bearer, String qr, String timestamp) throws Exception {
    clock.set(timestamp);
    var response = send(BASE, bearer, qrBody(qr));
    assertThat(response.statusCode()).isIn(200, 201);
  }

  private int syncStateCount() {
    return jdbc.sql("SELECT count(*) FROM zac_attendance_sync_state").query(Integer.class).single();
  }

  private int itemCount() {
    return jdbc.sql("SELECT count(*) FROM zac_attendance_sync_items").query(Integer.class).single();
  }

  private String syncState(String code, LocalDate date) {
    return jdbc.sql(
            "SELECT state FROM zac_attendance_sync_state "
                + "WHERE employee_id = (SELECT id FROM employees WHERE source_employee_code = :code) "
                + "AND attendance_date = :date")
        .param("code", code)
        .param("date", date)
        .query(String.class)
        .single();
  }

  private int syncAttemptCount(String code, LocalDate date) {
    return jdbc.sql(
            "SELECT attempt_count FROM zac_attendance_sync_state "
                + "WHERE employee_id = (SELECT id FROM employees WHERE source_employee_code = :code) "
                + "AND attendance_date = :date")
        .param("code", code)
        .param("date", date)
        .query(Integer.class)
        .single();
  }

  private static OrganizationSnapshot snapshotWithNewHire() {
    var employees = baseEmployees();
    employees.add(
        new Employee(
            "DEMO-010", "架空新入社員", true, true, null, List.of(), "new.hire@example.invalid"));
    return new OrganizationSnapshot(true, departments(), employees);
  }

  private static OrganizationSnapshot snapshotWithEmailForEmployeeA() {
    var employees = baseEmployees();
    employees.set(
        0,
        new Employee(
            "DEMO-001",
            "社員A",
            true,
            true,
            null,
            List.of("FICTIONAL-SALES-HQ"),
            "new.hire@example.invalid"));
    return new OrganizationSnapshot(true, departments(), employees);
  }

  private static List<Employee> baseEmployees() {
    return new ArrayList<>(
        List.of(
            employee("DEMO-001", "社員A", List.of("FICTIONAL-SALES-HQ")),
            employee("DEMO-002", "社員B", List.of("FICTIONAL-TECH-HQ")),
            employee("DEMO-003", "閲覧テスト利用者", List.of()),
            new Employee(
                "DEMO-004",
                "法人営業部長",
                true,
                true,
                "DEPARTMENT_HEAD",
                List.of("FICTIONAL-CORPORATE-SALES")),
            employee("DEMO-005", "管理者", List.of("FICTIONAL-TECH-HQ")),
            employee("DEMO-006", "閲覧範囲付き管理者", List.of("FICTIONAL-CORPORATE-SALES")),
            new Employee("DEMO-007", "部署未割当社員", true, true, "STAFF", List.of()),
            employee("DEMO-008", "社員C", List.of("FICTIONAL-SALES-WEST")),
            employee(
                "DEMO-009",
                "社員D",
                List.of("FICTIONAL-SALES-HQ", "FICTIONAL-CORPORATE-SALES", "FICTIONAL-TECH-HQ"))));
  }

  private static List<Department> departments() {
    return List.of(
        new Department("FICTIONAL-COMPANY", "全社", null, true),
        new Department("FICTIONAL-SALES-HQ", "営業本部", "FICTIONAL-COMPANY", true),
        new Department("FICTIONAL-TECH-HQ", "技術本部", "FICTIONAL-COMPANY", true),
        new Department("FICTIONAL-CORPORATE-SALES", "法人営業部", "FICTIONAL-SALES-HQ", true),
        new Department("FICTIONAL-SALES-PLANNING", "営業企画部", "FICTIONAL-SALES-HQ", true),
        new Department("FICTIONAL-SALES-EAST", "東日本営業課", "FICTIONAL-CORPORATE-SALES", true),
        new Department("FICTIONAL-SALES-WEST", "西日本営業課", "FICTIONAL-CORPORATE-SALES", true),
        new Department("FICTIONAL-DEVELOPMENT", "開発部", "FICTIONAL-TECH-HQ", true),
        new Department("FICTIONAL-QUALITY", "品質保証部", "FICTIONAL-TECH-HQ", true),
        new Department("FICTIONAL-APP-DEVELOPMENT", "アプリ開発課", "FICTIONAL-DEVELOPMENT", true),
        new Department("FICTIONAL-PLATFORM-DEVELOPMENT", "基盤開発課", "FICTIONAL-DEVELOPMENT", true));
  }

  private static Employee employee(String code, String name, List<String> departments) {
    return new Employee(code, name, true, true, null, departments);
  }

  private static final class DurationHolder {
    private static final java.time.Duration FIVE_SECONDS = java.time.Duration.ofSeconds(5);
  }

  private static final class LocalMockZac implements AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpServer server;
    private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.SUCCESS);
    private final List<JsonNode> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile CountDownLatch requestEntered;
    private volatile CountDownLatch releaseRequest;

    private LocalMockZac(HttpServer server) {
      this.server = server;
    }

    static LocalMockZac start() {
      try {
        var address = new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0);
        HttpServer server = HttpServer.create(address, 0);
        var mock = new LocalMockZac(server);
        server.createContext("/mock/attendance-batches", mock::handle);
        server.start();
        return mock;
      } catch (IOException exception) {
        throw new ExceptionInInitializerError(exception);
      }
    }

    String baseUrl() {
      return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    int requestCount() {
      return requests.size();
    }

    List<JsonNode> requests() {
      return List.copyOf(requests);
    }

    void mode(Mode next) {
      mode.set(next);
    }

    void blockNextRequest() {
      requestEntered = new CountDownLatch(1);
      releaseRequest = new CountDownLatch(1);
      mode(Mode.BLOCK);
    }

    boolean awaitRequest(java.time.Duration timeout) throws InterruptedException {
      return requestEntered.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    void releaseBlockedRequest() {
      releaseRequest.countDown();
      mode(Mode.SUCCESS);
    }

    void reset() {
      mode(Mode.SUCCESS);
      requests.clear();
      requestEntered = null;
      releaseRequest = null;
    }

    private void handle(HttpExchange exchange) throws IOException {
      JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
      requests.add(request);
      Mode selectedMode = mode.get();
      if (selectedMode == Mode.BLOCK) {
        requestEntered.countDown();
        try {
          if (!releaseRequest.await(10, TimeUnit.SECONDS)) {
            send(exchange, 504, "{}");
            return;
          }
        } catch (InterruptedException exception) {
          Thread.currentThread().interrupt();
          send(exchange, 500, "{}");
          return;
        }
      }
      if (selectedMode == Mode.DROP_RESPONSE) {
        exchange.close();
        return;
      }
      if (selectedMode == Mode.INVALID_RESPONSE) {
        send(exchange, 200, "{\"unexpected\":true}");
        return;
      }

      var entries = new ArrayList<JsonNode>();
      request.path("entries").forEach(entries::add);
      var results = new ArrayList<Map<String, Object>>();
      int accepted = 0;
      int alreadyPresent = 0;
      int rejected = 0;
      for (int index = 0; index < entries.size(); index++) {
        JsonNode entry = entries.get(index);
        boolean success =
            selectedMode == Mode.SUCCESS
                || selectedMode == Mode.BLOCK
                || (selectedMode == Mode.PARTIAL && index == 0);
        if (success) accepted++;
        String outcome;
        if (selectedMode == Mode.ALREADY_RECORDED) {
          outcome = "already_present";
          alreadyPresent++;
        } else if (success) {
          outcome = "accepted";
        } else {
          outcome = "rejected";
          rejected++;
        }
        var row = new java.util.LinkedHashMap<String, Object>();
        row.put("index", index);
        row.put("employeeCode", entry.path("employeeCode").stringValue());
        row.put("outcome", outcome);
        results.add(row);
      }
      var response = new java.util.LinkedHashMap<String, Object>();
      response.put("contract", "attendance-sync-demo/v1");
      response.put("recordCount", entries.size());
      response.put("acceptedCount", accepted);
      response.put("alreadyPresentCount", alreadyPresent);
      response.put("rejectedCount", rejected);
      response.put("entries", results);
      send(exchange, 200, JSON.writeValueAsString(response));
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
      exchange.sendResponseHeaders(status, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    }

    @Override
    public void close() {
      server.stop(0);
    }

    enum Mode {
      SUCCESS,
      PARTIAL,
      ALREADY_RECORDED,
      FAILURE,
      INVALID_RESPONSE,
      DROP_RESPONSE,
      BLOCK
    }
  }
}
