package jp.example.attendance.zacbatch;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import jp.example.attendance.zacbatch.ZacAttendanceClient.MockResponse;
import jp.example.attendance.zacbatch.ZacAttendanceClient.SelectedAttendance;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** One-shot, non-HTTP batch entry point for the explicit local mock profile. */
@Service
@Profile("(dev & zac-mock) | public-demo")
public class ZacAttendanceBatchService {
  private final ZacAttendanceBatchRepository repository;
  private final ZacAttendanceBatchLock batchLock;
  private final ZacAttendanceClient client;
  private final TransactionTemplate transactions;

  ZacAttendanceBatchService(
      ZacAttendanceBatchRepository repository,
      ZacAttendanceBatchLock batchLock,
      ZacAttendanceClient client,
      PlatformTransactionManager transactionManager) {
    this.repository = repository;
    this.batchLock = batchLock;
    this.client = client;
    this.transactions = new TransactionTemplate(transactionManager);
  }

  public ZacAttendanceBatchResult runOnce() {
    var lease = batchLock.tryAcquire();
    if (lease.isEmpty()) {
      return new ZacAttendanceBatchResult(null, "already_running", 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    var batchLease = lease.orElseThrow();
    try {
      UUID runId = UUID.randomUUID();
      List<SelectedAttendance> selected =
          Objects.requireNonNull(transactions.execute(transaction -> claimRows(runId)));
      if (!selected.isEmpty()) {
        transactions.executeWithoutResult(transaction -> submitClaim(runId, selected));
      }
      return repository.result(runId);
    } finally {
      batchLease.close();
    }
  }

  private List<SelectedAttendance> claimRows(UUID runId) {
    repository.lockOrganizationSnapshot();
    repository.markAbandonedClaimsUnknown();
    repository.createRun(runId, repository.countWaitingForMemberCode());
    var selected = List.copyOf(repository.claimEligible(runId));
    if (selected.isEmpty()) repository.finishEmptyRun(runId);
    return selected;
  }

  private void submitClaim(UUID runId, List<SelectedAttendance> selected) {
    var currentByKey = new HashMap<AttendanceKey, SelectedAttendance>();
    for (SelectedAttendance current : repository.lockClaimedRows(runId)) {
      currentByKey.put(new AttendanceKey(current.employeeId(), current.attendanceDate()), current);
    }

    var sendable = new ArrayList<SelectedAttendance>();
    for (SelectedAttendance claimed : selected) {
      SelectedAttendance current =
          currentByKey.get(new AttendanceKey(claimed.employeeId(), claimed.attendanceDate()));
      if (current == null
          || current.memberCode() == null
          || !claimed.checkedAt().equals(current.checkedAt())
          || !claimed.memberCode().equals(current.memberCode())) {
        repository.markNotSubmitted(runId, claimed);
        continue;
      }
      repository.markInFlight(runId, claimed);
      sendable.add(claimed);
    }

    if (!sendable.isEmpty()) {
      repository.updateSubmittedCount(runId, sendable.size());
      recordSubmissionResults(runId, sendable, client.importAttendances(sendable));
    }
    repository.finishRun(runId);
  }

  private void recordSubmissionResults(
      UUID runId, List<SelectedAttendance> submitted, MockResponse response) {
    if (response.isUnknown()) {
      for (SelectedAttendance attendance : submitted) {
        repository.recordOutcome(
            runId, attendance, "outcome_unknown", response.unknownCategory(), false);
      }
      return;
    }

    for (int index = 0; index < submitted.size(); index++) {
      SelectedAttendance attendance = submitted.get(index);
      switch (response.results().get(index)) {
        case SUCCEEDED ->
            repository.recordOutcome(runId, attendance, "succeeded", "succeeded", true);
        case ALREADY_RECORDED ->
            repository.recordOutcome(
                runId, attendance, "already_recorded", "already_recorded", true);
        case RETRYABLE_FAILURE -> {
          String state =
              attendance.previousAttempts() + 1 >= 5 ? "retry_exhausted" : "retryable_failure";
          repository.recordOutcome(runId, attendance, state, "row_rejected", true);
        }
      }
    }
  }

  private record AttendanceKey(UUID employeeId, LocalDate attendanceDate) {}
}
