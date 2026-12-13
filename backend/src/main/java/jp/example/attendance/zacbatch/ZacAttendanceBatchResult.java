package jp.example.attendance.zacbatch;

import java.util.UUID;

/** Aggregate result for one explicitly triggered batch run. */
public record ZacAttendanceBatchResult(
    UUID runId,
    String outcome,
    int waitingForMemberCode,
    int selected,
    int submitted,
    int succeeded,
    int alreadyRecorded,
    int retryableFailures,
    int retryExhausted,
    int outcomeUnknown,
    int notSubmitted) {}
