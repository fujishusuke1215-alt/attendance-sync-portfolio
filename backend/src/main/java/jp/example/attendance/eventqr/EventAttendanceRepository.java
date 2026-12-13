package jp.example.attendance.eventqr;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class EventAttendanceRepository {
  private final JdbcClient jdbc;

  EventAttendanceRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  boolean active(UUID employee) {
    return jdbc.sql("SELECT active FROM employees WHERE id = :employee FOR SHARE")
        .param("employee", employee)
        .query(Boolean.class)
        .optional()
        .orElse(false);
  }

  Saved record(UUID occurrence, UUID employee, LocalDate day, Instant recordedAt) {
    var inserted =
        jdbc.sql(
                """
            INSERT INTO event_attendances (occurrence_id, employee_id, attendance_date, recorded_at)
            VALUES (:occurrence, :employee, :day, :recordedAt)
            ON CONFLICT (occurrence_id, employee_id, attendance_date) DO NOTHING
            RETURNING recorded_at
            """)
            .param("occurrence", occurrence)
            .param("employee", employee)
            .param("day", day)
            .param("recordedAt", recordedAt.atOffset(ZoneOffset.UTC))
            .query(OffsetDateTime.class)
            .optional();
    if (inserted.isPresent()) return new Saved(inserted.get().toInstant(), true);

    // A separate READ COMMITTED statement sees the winner of a concurrent insert.
    var first =
        jdbc.sql(
                """
            SELECT recorded_at FROM event_attendances
            WHERE occurrence_id = :occurrence AND employee_id = :employee AND attendance_date = :day
            """)
            .param("occurrence", occurrence)
            .param("employee", employee)
            .param("day", day)
            .query(OffsetDateTime.class)
            .single();
    return new Saved(first.toInstant(), false);
  }

  record Saved(Instant recordedAt, boolean created) {}
}
