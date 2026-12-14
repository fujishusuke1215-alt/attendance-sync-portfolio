package jp.example.attendance.zacbatch;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.zacbatch.ZacAttendanceClient.SelectedAttendance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ZacAttendanceBatchRepository {
  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  ZacAttendanceBatchRepository(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  void createRun(UUID runId, int waitingForMemberCode) {
    jdbc.sql(
            "INSERT INTO zac_attendance_sync_runs (id, status, waiting_for_member_code_count) "
                + "VALUES (:id, 'running', :waiting)")
        .param("id", runId)
        .param("waiting", waitingForMemberCode)
        .update();
  }

  int countWaitingForMemberCode() {
    return jdbc.sql(
            "SELECT count(*) FROM attendance_check_ins check_in "
                + "LEFT JOIN employees employee ON employee.id = check_in.employee_id "
                + "WHERE employee.id IS NULL OR employee.source_employee_code IS NULL "
                + "OR btrim(employee.source_employee_code) = ''")
        .query(Integer.class)
        .single();
  }

  List<SelectedAttendance> claimEligible(UUID runId) {
    List<SelectedAttendance> eligible =
        jdbc.sql(
                """
                SELECT check_in.employee_id, check_in.attendance_date, check_in.checked_at,
                       employee.source_employee_code, COALESCE(state.attempt_count, 0) AS attempts
                FROM attendance_check_ins check_in
                JOIN employees employee ON employee.id = check_in.employee_id
                LEFT JOIN zac_attendance_sync_state state
                  ON state.employee_id = check_in.employee_id
                 AND state.attendance_date = check_in.attendance_date
                WHERE employee.source_employee_code IS NOT NULL
                  AND btrim(employee.source_employee_code) <> ''
                  AND (state.employee_id IS NULL OR state.state = 'pending'
                    OR (state.state = 'retryable_failure' AND state.attempt_count < 5))
                ORDER BY check_in.attendance_date, check_in.employee_id
                FOR UPDATE OF check_in, employee
                """)
            .query(
                (row, index) ->
                    new SelectedAttendance(
                        row.getObject("employee_id", UUID.class),
                        row.getObject("attendance_date", LocalDate.class),
                        row.getObject("checked_at", OffsetDateTime.class).toInstant(),
                        row.getString("source_employee_code").trim(),
                        row.getInt("attempts")))
            .list();

    for (SelectedAttendance attendance : eligible) {
      jdbc.sql(
              "INSERT INTO zac_attendance_sync_state "
                  + "(employee_id, attendance_date, state, attempt_count) "
                  + "VALUES (:employee, :date, 'pending', 0) ON CONFLICT DO NOTHING")
          .param("employee", attendance.employeeId())
          .param("date", attendance.attendanceDate())
          .update();
      int claimed =
          jdbc.sql(
                  "UPDATE zac_attendance_sync_state SET state = 'claimed', claimed_run_id = :run, "
                      + "updated_at = clock_timestamp() WHERE employee_id = :employee "
                      + "AND attendance_date = :date AND attempt_count = :attempts "
                      + "AND state IN ('pending', 'retryable_failure') AND attempt_count < 5")
              .param("run", runId)
              .param("employee", attendance.employeeId())
              .param("date", attendance.attendanceDate())
              .param("attempts", attendance.previousAttempts())
              .update();
      if (claimed != 1) {
        throw new IllegalStateException("A selected attendance row could not be claimed.");
      }
      jdbc.sql(
              "INSERT INTO zac_attendance_sync_items "
                  + "(run_id, employee_id, attendance_date, attempt_number, outcome) "
                  + "VALUES (:run, :employee, :date, :attempt, 'claimed')")
          .param("run", runId)
          .param("employee", attendance.employeeId())
          .param("date", attendance.attendanceDate())
          .param("attempt", attendance.previousAttempts() + 1)
          .update();
    }
    jdbc.sql("UPDATE zac_attendance_sync_runs SET claimed_count = :count WHERE id = :run")
        .param("count", eligible.size())
        .param("run", runId)
        .update();
    return List.copyOf(eligible);
  }

  void lockOrganizationSnapshot() {
    template.execute("SELECT pg_advisory_xact_lock(271828, 182845)");
  }

  void markAbandonedClaimsUnknown() {
    jdbc.sql(
            "UPDATE zac_attendance_sync_items item SET outcome = 'outcome_unknown', "
                + "result_category = 'interrupted', completed_at = clock_timestamp() "
                + "FROM zac_attendance_sync_state state "
                + "WHERE item.run_id = state.claimed_run_id "
                + "AND item.employee_id = state.employee_id "
                + "AND item.attendance_date = state.attendance_date "
                + "AND item.outcome IN ('claimed', 'in_flight') "
                + "AND state.state IN ('claimed', 'in_flight')")
        .update();
    jdbc.sql(
            "UPDATE zac_attendance_sync_state SET state = 'outcome_unknown', claimed_run_id = NULL, "
                + "last_result_category = 'interrupted', updated_at = clock_timestamp() "
                + "WHERE state IN ('claimed', 'in_flight')")
        .update();
    jdbc.sql(
            "UPDATE zac_attendance_sync_runs run SET status = 'outcome_unknown', "
                + "finished_at = clock_timestamp(), "
                + "outcome_unknown_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'outcome_unknown'), "
                + "not_submitted_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'not_submitted') "
                + "WHERE run.status = 'running' AND EXISTS (SELECT 1 FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'outcome_unknown')")
        .update();
  }

  List<SelectedAttendance> lockClaimedRows(UUID runId) {
    return jdbc.sql(
            """
            SELECT check_in.employee_id, check_in.attendance_date, check_in.checked_at,
                   employee.source_employee_code, state.attempt_count AS attempts
            FROM zac_attendance_sync_items item
            JOIN zac_attendance_sync_state state
              ON state.employee_id = item.employee_id AND state.attendance_date = item.attendance_date
             AND state.claimed_run_id = item.run_id AND state.state = 'claimed'
            JOIN attendance_check_ins check_in
              ON check_in.employee_id = item.employee_id AND check_in.attendance_date = item.attendance_date
            JOIN employees employee ON employee.id = item.employee_id
            WHERE item.run_id = :run AND item.outcome = 'claimed'
            ORDER BY item.attendance_date, item.employee_id
            FOR UPDATE OF check_in, employee, state
            """)
        .param("run", runId)
        .query(
            (row, index) ->
                new SelectedAttendance(
                    row.getObject("employee_id", UUID.class),
                    row.getObject("attendance_date", LocalDate.class),
                    row.getObject("checked_at", OffsetDateTime.class).toInstant(),
                    row.getString("source_employee_code") == null
                        ? null
                        : row.getString("source_employee_code").trim(),
                    row.getInt("attempts")))
        .list();
  }

  void markNotSubmitted(UUID runId, SelectedAttendance attendance) {
    jdbc.sql(
            "UPDATE zac_attendance_sync_state SET state = CASE WHEN attempt_count = 0 "
                + "THEN 'pending' ELSE 'retryable_failure' END, claimed_run_id = NULL, "
                + "last_result_category = 'snapshot_changed', updated_at = clock_timestamp() "
                + "WHERE employee_id = :employee AND attendance_date = :date "
                + "AND claimed_run_id = :run")
        .param("employee", attendance.employeeId())
        .param("date", attendance.attendanceDate())
        .param("run", runId)
        .update();
    jdbc.sql(
            "UPDATE zac_attendance_sync_items SET outcome = 'not_submitted', "
                + "result_category = 'snapshot_changed', completed_at = clock_timestamp() "
                + "WHERE run_id = :run AND employee_id = :employee AND attendance_date = :date")
        .param("run", runId)
        .param("employee", attendance.employeeId())
        .param("date", attendance.attendanceDate())
        .update();
  }

  void markInFlight(UUID runId, SelectedAttendance attendance) {
    int updated =
        jdbc.sql(
                "UPDATE zac_attendance_sync_state SET state = 'in_flight', "
                    + "attempt_count = attempt_count + 1, last_run_id = :run, "
                    + "updated_at = clock_timestamp() "
                    + "WHERE employee_id = :employee AND attendance_date = :date "
                    + "AND state = 'claimed' AND claimed_run_id = :run "
                    + "AND attempt_count = :attempts AND attempt_count < 5")
            .param("run", runId)
            .param("employee", attendance.employeeId())
            .param("date", attendance.attendanceDate())
            .param("attempts", attendance.previousAttempts())
            .update();
    if (updated != 1) throw new IllegalStateException("A claimed attendance row changed state.");
    jdbc.sql(
            "UPDATE zac_attendance_sync_items SET outcome = 'in_flight' "
                + "WHERE run_id = :run AND employee_id = :employee AND attendance_date = :date "
                + "AND outcome = 'claimed'")
        .param("run", runId)
        .param("employee", attendance.employeeId())
        .param("date", attendance.attendanceDate())
        .update();
  }

  void recordOutcome(
      UUID runId,
      SelectedAttendance attendance,
      String state,
      String resultCategory,
      boolean submitted) {
    jdbc.sql(
            "UPDATE zac_attendance_sync_state SET state = :state, claimed_run_id = NULL, "
                + "last_attempted_at = CASE WHEN :submitted THEN :checkedAt ELSE last_attempted_at END, "
                + "last_result_category = :category, updated_at = clock_timestamp() "
                + "WHERE employee_id = :employee AND attendance_date = :date "
                + "AND claimed_run_id = :run")
        .param("state", state)
        .param("submitted", submitted)
        .param("checkedAt", OffsetDateTime.ofInstant(attendance.checkedAt(), ZoneOffset.UTC))
        .param("category", resultCategory)
        .param("employee", attendance.employeeId())
        .param("date", attendance.attendanceDate())
        .param("run", runId)
        .update();
    jdbc.sql(
            "UPDATE zac_attendance_sync_items SET outcome = :state, result_category = :category, "
                + "completed_at = clock_timestamp() WHERE run_id = :run "
                + "AND employee_id = :employee AND attendance_date = :date")
        .param("state", state)
        .param("category", resultCategory)
        .param("run", runId)
        .param("employee", attendance.employeeId())
        .param("date", attendance.attendanceDate())
        .update();
  }

  void updateSubmittedCount(UUID runId, int submitted) {
    jdbc.sql("UPDATE zac_attendance_sync_runs SET submitted_count = :submitted WHERE id = :run")
        .param("submitted", submitted)
        .param("run", runId)
        .update();
  }

  void finishRun(UUID runId) {
    jdbc.sql(
            "UPDATE zac_attendance_sync_runs run SET "
                + "status = CASE "
                + "WHEN EXISTS (SELECT 1 FROM zac_attendance_sync_items item WHERE item.run_id = run.id "
                + "AND item.outcome = 'outcome_unknown') THEN 'outcome_unknown' "
                + "WHEN EXISTS (SELECT 1 FROM zac_attendance_sync_items item WHERE item.run_id = run.id "
                + "AND item.outcome IN ('retryable_failure', 'retry_exhausted', 'not_submitted')) "
                + "THEN 'completed_with_errors' ELSE 'completed' END, "
                + "finished_at = clock_timestamp(), "
                + "succeeded_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'succeeded'), "
                + "already_recorded_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'already_recorded'), "
                + "retryable_failure_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'retryable_failure'), "
                + "retry_exhausted_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'retry_exhausted'), "
                + "outcome_unknown_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'outcome_unknown'), "
                + "not_submitted_count = (SELECT count(*) FROM zac_attendance_sync_items item "
                + "WHERE item.run_id = run.id AND item.outcome = 'not_submitted') "
                + "WHERE run.id = :run AND run.status = 'running'")
        .param("run", runId)
        .update();
  }

  ZacAttendanceBatchResult result(UUID runId) {
    return jdbc.sql(
            "SELECT id, status, waiting_for_member_code_count, claimed_count, submitted_count, "
                + "succeeded_count, already_recorded_count, retryable_failure_count, "
                + "retry_exhausted_count, outcome_unknown_count, not_submitted_count "
                + "FROM zac_attendance_sync_runs WHERE id = :run")
        .param("run", runId)
        .query(
            (row, index) ->
                new ZacAttendanceBatchResult(
                    row.getObject("id", UUID.class),
                    row.getString("status"),
                    row.getInt("waiting_for_member_code_count"),
                    row.getInt("claimed_count"),
                    row.getInt("submitted_count"),
                    row.getInt("succeeded_count"),
                    row.getInt("already_recorded_count"),
                    row.getInt("retryable_failure_count"),
                    row.getInt("retry_exhausted_count"),
                    row.getInt("outcome_unknown_count"),
                    row.getInt("not_submitted_count")))
        .single();
  }

  Optional<ZacAttendanceBatchResult> latestResult() {
    return jdbc.sql(
            "SELECT id, status, waiting_for_member_code_count, claimed_count, submitted_count, "
                + "succeeded_count, already_recorded_count, retryable_failure_count, "
                + "retry_exhausted_count, outcome_unknown_count, not_submitted_count "
                + "FROM zac_attendance_sync_runs ORDER BY started_at DESC, id DESC LIMIT 1")
        .query(
            (row, index) ->
                new ZacAttendanceBatchResult(
                    row.getObject("id", UUID.class),
                    row.getString("status"),
                    row.getInt("waiting_for_member_code_count"),
                    row.getInt("claimed_count"),
                    row.getInt("submitted_count"),
                    row.getInt("succeeded_count"),
                    row.getInt("already_recorded_count"),
                    row.getInt("retryable_failure_count"),
                    row.getInt("retry_exhausted_count"),
                    row.getInt("outcome_unknown_count"),
                    row.getInt("not_submitted_count")))
        .optional();
  }

  void finishEmptyRun(UUID runId) {
    finishRun(runId);
  }
}
