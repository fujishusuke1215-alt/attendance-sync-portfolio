package jp.example.attendance.accesslog;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AccessLogModels {
  private AccessLogModels() {}

  public record ImportSummary(
      UUID id,
      LocalDate periodStart,
      LocalDate periodEnd,
      String status,
      long sourceRowCount,
      long importedEntryCount,
      long unresolvedCardCount,
      long parseErrorCount,
      UUID uploadedByEmployeeId,
      String uploadedByName,
      Instant uploadedAt) {}

  public record CoveredPeriod(LocalDate periodStart, LocalDate periodEnd) {}

  public record Reconciliation(
      LocalDate from,
      LocalDate to,
      List<CoveredPeriod> coveredPeriods,
      List<ReconciliationRow> rows) {}

  public record ReconciliationRow(
      UUID employeeId,
      String displayName,
      List<String> departments,
      LocalDate date,
      Instant checkedAt,
      Instant firstEntryAt,
      String status) {}
}
