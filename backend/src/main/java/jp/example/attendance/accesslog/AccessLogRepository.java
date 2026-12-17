package jp.example.attendance.accesslog;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import jp.example.attendance.accesslog.AccessLogModels.CoveredPeriod;
import jp.example.attendance.accesslog.AccessLogModels.ImportSummary;
import jp.example.attendance.accesslog.AccessLogModels.Reconciliation;
import jp.example.attendance.accesslog.AccessLogModels.ReconciliationRow;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AccessLogRepository {
  private static final int IMPORT_LOCK_KEY = 0x41434345;
  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  AccessLogRepository(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  boolean hasAttendanceScope(UUID viewerId) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM attendance_viewable_departments(:viewerId))")
        .param("viewerId", viewerId)
        .query(Boolean.class)
        .single();
  }

  Set<UUID> existingCardOwners() {
    // Older workspaces lack some demo employees. Keep historical entries for inactive owners.
    return Set.copyOf(
        jdbc.sql("SELECT id FROM employees WHERE id IN (:ids)")
            .param("ids", DemoAccessCardResolver.candidateEmployeeIds())
            .query(UUID.class)
            .list());
  }

  @SuppressWarnings("deprecation")
  ImportSummary replacePeriod(UUID actorId, AccessLogCsvParser.Parsed parsed) {
    jdbc.sql(
            "SELECT pg_advisory_xact_lock(current_schema()::text::regnamespace::oid::int, :lockKey)")
        .param("lockKey", IMPORT_LOCK_KEY)
        .query((row, index) -> 1)
        .single();

    UUID superseded =
        jdbc.sql(
                "SELECT id FROM access_log_imports "
                    + "WHERE period_start = :periodStart AND period_end = :periodEnd "
                    + "AND status = 'active' FOR UPDATE")
            .param("periodStart", parsed.periodStart())
            .param("periodEnd", parsed.periodEnd())
            .query(UUID.class)
            .optional()
            .orElse(null);
    if (superseded != null) {
      jdbc.sql("UPDATE access_log_imports SET status = 'superseded' WHERE id = :id")
          .param("id", superseded)
          .update();
    }

    UUID id =
        jdbc.sql(
                "INSERT INTO access_log_imports "
                    + "(period_start, period_end, uploaded_by_employee_id, status, source_row_count, "
                    + "imported_entry_count, unresolved_card_count, parse_error_count, supersedes_import_id) "
                    + "VALUES (:periodStart, :periodEnd, :actor, 'active', :sourceRows, :entries, "
                    + ":unresolved, :parseErrors, :superseded) RETURNING id")
            .param("periodStart", parsed.periodStart())
            .param("periodEnd", parsed.periodEnd())
            .param("actor", actorId)
            .param("sourceRows", parsed.sourceRowCount())
            .param("entries", parsed.entries().size())
            .param("unresolved", parsed.unresolvedCardCount())
            .param("parseErrors", parsed.parseErrorCount())
            .param("superseded", superseded)
            .query(UUID.class)
            .single();

    template.batchUpdate(
        "INSERT INTO access_log_entries (import_id, employee_id, entry_date, first_entry_at) "
            + "VALUES (?, ?, ?, ?)",
        parsed.entries(),
        500,
        (statement, entry) -> bindEntry(statement, id, entry));
    return findImport(id);
  }

  List<ImportSummary> importHistory(int limit) {
    return jdbc.sql(
            "SELECT i.id, i.period_start, i.period_end, i.status, i.source_row_count, "
                + "i.imported_entry_count, i.unresolved_card_count, i.parse_error_count, "
                + "i.uploaded_by_employee_id, e.display_name AS uploaded_by_name, i.uploaded_at "
                + "FROM access_log_imports i JOIN employees e ON e.id = i.uploaded_by_employee_id "
                + "ORDER BY i.uploaded_at DESC, i.id DESC LIMIT :limit")
        .param("limit", limit)
        .query(AccessLogRepository::mapImportSummary)
        .list();
  }

  Reconciliation reconcile(UUID viewerId, LocalDate from, LocalDate to) {
    List<CoveredPeriod> periods =
        jdbc.sql(
                "SELECT period_start, period_end FROM access_log_imports "
                    + "WHERE status = 'active' AND period_end >= :fromDate AND period_start <= :toDate "
                    + "ORDER BY period_start")
            .param("fromDate", from)
            .param("toDate", to)
            .query(CoveredPeriod.class)
            .list();

    List<ReconciliationRow> rows =
        jdbc.sql(
                "WITH members AS ( "
                    + "  SELECT e.id AS employee_id, e.display_name, "
                    + "         array_agg(DISTINCT d.display_name ORDER BY d.display_name) AS departments "
                    + "  FROM attendance_viewable_memberships(:viewerId) scope "
                    + "  JOIN employees e ON e.id = scope.employee_id AND e.active "
                    + "  JOIN departments d ON d.id = scope.department_id "
                    + "  GROUP BY e.id, e.display_name "
                    + "), entries AS ( "
                    + "  SELECT entry.employee_id, entry.entry_date AS day, min(entry.first_entry_at) AS first_entry_at "
                    + "  FROM access_log_entries entry "
                    + "  JOIN access_log_imports batch ON batch.id = entry.import_id AND batch.status = 'active' "
                    + "  WHERE batch.period_end >= :fromDate AND batch.period_start <= :toDate "
                    + "    AND entry.entry_date BETWEEN :fromDate AND :toDate "
                    + "    AND EXISTS (SELECT 1 FROM members m WHERE m.employee_id = entry.employee_id) "
                    + "  GROUP BY entry.employee_id, entry.entry_date "
                    + "), checks AS ( "
                    + "  SELECT check_in.employee_id, check_in.attendance_date AS day, check_in.checked_at "
                    + "  FROM attendance_check_ins check_in "
                    + "  WHERE check_in.attendance_date BETWEEN :fromDate AND :toDate "
                    + "    AND EXISTS (SELECT 1 FROM members m WHERE m.employee_id = check_in.employee_id) "
                    + "    AND EXISTS (SELECT 1 FROM access_log_imports batch "
                    + "                WHERE batch.status = 'active' "
                    + "                  AND check_in.attendance_date BETWEEN batch.period_start AND batch.period_end) "
                    + ") "
                    + "SELECT m.employee_id, m.display_name, m.departments, COALESCE(en.day, ch.day) AS day, "
                    + "       ch.checked_at, en.first_entry_at "
                    + "FROM entries en FULL OUTER JOIN checks ch "
                    + "  ON ch.employee_id = en.employee_id AND ch.day = en.day "
                    + "JOIN members m ON m.employee_id = COALESCE(en.employee_id, ch.employee_id) "
                    + "WHERE COALESCE(en.day, ch.day) BETWEEN :fromDate AND :toDate "
                    + "  AND EXTRACT(ISODOW FROM COALESCE(en.day, ch.day)) < 6 "
                    + "  AND NOT EXISTS (SELECT 1 FROM attendance_holidays holiday "
                    + "                  WHERE holiday.holiday_date = COALESCE(en.day, ch.day)) "
                    + "ORDER BY day DESC, m.display_name, m.employee_id")
            .param("viewerId", viewerId)
            .param("fromDate", from)
            .param("toDate", to)
            .query(
                (row, index) -> {
                  var departments = row.getArray("departments");
                  List<String> names;
                  try {
                    names = List.of((String[]) departments.getArray());
                  } finally {
                    departments.free();
                  }
                  LocalDate date = row.getObject("day", LocalDate.class);
                  var checkedAt = row.getObject("checked_at", OffsetDateTime.class);
                  var firstEntry = row.getObject("first_entry_at", OffsetDateTime.class);
                  return new ReconciliationRow(
                      row.getObject("employee_id", UUID.class),
                      row.getString("display_name"),
                      names,
                      date,
                      checkedAt == null ? null : checkedAt.toInstant(),
                      firstEntry == null ? null : firstEntry.toInstant(),
                      status(checkedAt, firstEntry));
                })
            .list();
    return new Reconciliation(from, to, periods, rows);
  }

  private ImportSummary findImport(UUID id) {
    return jdbc.sql(
            "SELECT i.id, i.period_start, i.period_end, i.status, i.source_row_count, "
                + "i.imported_entry_count, i.unresolved_card_count, i.parse_error_count, "
                + "i.uploaded_by_employee_id, e.display_name AS uploaded_by_name, i.uploaded_at "
                + "FROM access_log_imports i JOIN employees e ON e.id = i.uploaded_by_employee_id "
                + "WHERE i.id = :id")
        .param("id", id)
        .query(AccessLogRepository::mapImportSummary)
        .single();
  }

  private static void bindEntry(
      PreparedStatement statement, UUID importId, AccessLogCsvParser.Entry entry)
      throws SQLException {
    statement.setObject(1, importId);
    statement.setObject(2, entry.employeeId());
    statement.setObject(3, entry.date());
    statement.setTimestamp(4, Timestamp.from(entry.firstEntryAt()));
  }

  private static ImportSummary mapImportSummary(java.sql.ResultSet row, int index)
      throws SQLException {
    return new ImportSummary(
        row.getObject("id", UUID.class),
        row.getObject("period_start", LocalDate.class),
        row.getObject("period_end", LocalDate.class),
        row.getString("status"),
        row.getLong("source_row_count"),
        row.getLong("imported_entry_count"),
        row.getLong("unresolved_card_count"),
        row.getLong("parse_error_count"),
        row.getObject("uploaded_by_employee_id", UUID.class),
        row.getString("uploaded_by_name"),
        row.getObject("uploaded_at", OffsetDateTime.class).toInstant());
  }

  private static String status(OffsetDateTime checkedAt, OffsetDateTime firstEntryAt) {
    if (checkedAt == null) return "entry_without_check_in";
    if (firstEntryAt == null) return "check_in_without_entry";
    return !checkedAt.toInstant().isAfter(firstEntryAt.toInstant().minusSeconds(60))
        ? "check_in_before_entry"
        : "consistent";
  }
}
