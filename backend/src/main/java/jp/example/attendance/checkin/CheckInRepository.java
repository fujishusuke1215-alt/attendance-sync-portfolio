package jp.example.attendance.checkin;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CheckInRepository {
  private static final RowMapper<CheckIn> CHECK_IN =
      (row, index) ->
          new CheckIn(
              row.getObject("attendance_date", LocalDate.class),
              row.getObject("checked_at", OffsetDateTime.class).toInstant());

  private final JdbcClient jdbc;

  CheckInRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public CheckIn.Result saveIfAbsent(UUID employeeId, CheckIn checkIn) {
    var inserted =
        jdbc.sql(
                """
                        INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)
                        VALUES (:employeeId, :date, :checkedAt)
                        ON CONFLICT (employee_id, attendance_date) DO NOTHING
                        RETURNING attendance_date, checked_at
                        """)
            .param("employeeId", employeeId)
            .param("date", checkIn.date())
            .param("checkedAt", checkIn.checkedAt().atOffset(ZoneOffset.UTC))
            .query(CHECK_IN)
            .optional();

    // A separate READ COMMITTED statement sees the row committed by a concurrent insert.
    return inserted
        .map(saved -> new CheckIn.Result(saved, true))
        .orElseGet(
            () -> new CheckIn.Result(findForDate(employeeId, checkIn.date()).orElseThrow(), false));
  }

  public Optional<CheckIn> findForDate(UUID employeeId, LocalDate date) {
    return jdbc.sql(
            """
                        SELECT attendance_date, checked_at
                        FROM attendance_check_ins
                        WHERE employee_id = :employeeId AND attendance_date = :date
                        """)
        .param("employeeId", employeeId)
        .param("date", date)
        .query(CHECK_IN)
        .optional();
  }

  List<CheckIn> findForMonth(UUID employeeId, YearMonth month) {
    return jdbc.sql(
            """
                        SELECT attendance_date, checked_at
                        FROM attendance_check_ins
                        WHERE employee_id = :employeeId AND attendance_date BETWEEN :first AND :last
                        ORDER BY attendance_date DESC
                        """)
        .param("employeeId", employeeId)
        .param("first", month.atDay(1))
        .param("last", month.atEndOfMonth())
        .query(CHECK_IN)
        .list();
  }
}
