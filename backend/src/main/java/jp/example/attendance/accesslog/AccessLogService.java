package jp.example.attendance.accesslog;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import jp.example.attendance.accesslog.AccessLogModels.ImportSummary;
import jp.example.attendance.accesslog.AccessLogModels.Reconciliation;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

@Service
class AccessLogService {
  private static final int MAX_RECONCILIATION_DAYS = 62;

  private final AccessLogCsvParser parser;
  private final AccessLogRepository repository;
  private final AdministratorAccess administrators;
  private final TransactionTemplate imports;

  AccessLogService(
      AccessLogCsvParser parser,
      AccessLogRepository repository,
      AdministratorAccess administrators,
      PlatformTransactionManager transactionManager) {
    this.parser = parser;
    this.repository = repository;
    this.administrators = administrators;
    this.imports = new TransactionTemplate(transactionManager);
    this.imports.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  public ImportSummary upload(UUID actorId, byte[] content) {
    requireImportPermission(actorId);
    AccessLogCsvParser.Parsed parsed;
    try {
      parsed = parser.parse(content, repository.existingCardOwners());
    } catch (AccessLogCsvParser.InvalidCsv ignored) {
      throw problem(
          HttpStatusCode.valueOf(422),
          "invalid_access_log_csv",
          "Select a UTF-8 or Shift_JIS CSV with the expected headings and a valid period.");
    }
    // Parsing can take time. Only hold a connection while reauthorizing and replacing the period.
    return imports.execute(
        transaction -> {
          administrators.lockAssignmentsForRead();
          requireImportPermission(actorId);
          return repository.replacePeriod(actorId, parsed);
        });
  }

  public void requireImportPermission(UUID actorId) {
    if (!administrators.allows(actorId)) throw denied();
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<ImportSummary> history(UUID actorId) {
    if (!administrators.allows(actorId)) throw denied();
    return repository.importHistory(100);
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Reconciliation reconcile(UUID viewerId, String fromText, String toText) {
    LocalDate from = parseDate(fromText);
    LocalDate to = parseDate(toText);
    long days = to.toEpochDay() - from.toEpochDay() + 1;
    if (from.isAfter(to) || days < 1 || days > MAX_RECONCILIATION_DAYS) {
      throw problem(
          HttpStatus.BAD_REQUEST,
          "invalid_access_log_range",
          "Select an inclusive date range of at most 62 days.");
    }
    if (!repository.hasAttendanceScope(viewerId)) {
      throw problem(
          HttpStatus.FORBIDDEN,
          "access_scope_required",
          "An attendance viewing scope is required to reconcile access logs.");
    }
    return repository.reconcile(viewerId, from, to);
  }

  private static LocalDate parseDate(String value) {
    if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
      throw invalidRange();
    }
    try {
      return LocalDate.parse(value);
    } catch (DateTimeParseException ignored) {
      throw invalidRange();
    }
  }

  private static ErrorResponseException invalidRange() {
    return problem(
        HttpStatus.BAD_REQUEST,
        "invalid_access_log_range",
        "Provide valid start and end dates for an inclusive range of at most 62 days.");
  }

  private static ErrorResponseException denied() {
    return problem(HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
  }

  private static ErrorResponseException problem(HttpStatusCode status, String code, String detail) {
    return new ErrorResponseException(status, ApiProblems.create(status, code, detail), null);
  }
}
