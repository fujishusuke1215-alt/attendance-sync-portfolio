package jp.example.attendance.event;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jp.example.attendance.event.EventAttendanceView.Attendee;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EventAttendanceViewRepository {
  List<EventAttendanceView.SeriesSummary> hiddenSeriesForExport() {
    return jdbc.sql(
            "SELECT id, name FROM event_series WHERE hidden_at IS NOT NULL ORDER BY name, id")
        .query(
            (row, index) ->
                new EventAttendanceView.SeriesSummary(
                    row.getObject("id", UUID.class), row.getString("name")))
        .list();
  }

  private static final String DEPARTMENTS =
      """
      ARRAY(
          SELECT DISTINCT d.display_name
          FROM employee_department_memberships m
          JOIN departments d ON d.id = m.department_id AND d.active
          WHERE m.employee_id = e.id AND m.active
          ORDER BY d.display_name
      ) AS departments
      """;
  private final JdbcClient jdbc;

  EventAttendanceViewRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public List<EventAttendanceView> forTeam(UUID viewer, LocalDate date) {
    var rows =
        jdbc.sql(
                """
        WITH membership AS (
            SELECT employee_id, array_agg(DISTINCT d.display_name ORDER BY d.display_name) AS departments
            FROM attendance_viewable_memberships(:viewer) scoped
            JOIN departments d ON d.id = scoped.department_id
            GROUP BY employee_id
        ), scoped_attendance AS (
            SELECT a.occurrence_id, e.id AS employee_id, e.display_name, m.departments, a.recorded_at
            FROM membership m
            JOIN event_attendances a ON a.employee_id = m.employee_id AND a.attendance_date = :date
            JOIN employees e ON e.id = m.employee_id
        )
        SELECT o.id AS occurrence_id, o.name AS occurrence_name, s.name AS series_name,
               a.employee_id, a.display_name, a.departments, a.recorded_at
        FROM event_occurrences o
        JOIN event_series s ON s.id = o.series_id
        LEFT JOIN scoped_attendance a ON a.occurrence_id = o.id
        WHERE o.hidden_at IS NULL AND s.hidden_at IS NULL AND :date BETWEEN o.start_date AND o.end_date
        ORDER BY s.name, s.id, o.start_date, o.name, o.id, a.display_name, a.employee_id
        """)
            .param("viewer", viewer)
            .param("date", date)
            .query(
                (row, index) ->
                    new TeamRow(
                        row.getObject("occurrence_id", UUID.class),
                        row.getString("occurrence_name"),
                        row.getString("series_name"),
                        row.getObject("employee_id", UUID.class) == null ? null : attendee(row)))
            .list();
    var events = new LinkedHashMap<UUID, EventAttendanceView>();
    for (var row : rows) {
      var event =
          events.computeIfAbsent(
              row.id(),
              id -> new EventAttendanceView(id, row.occurrence(), row.series(), new ArrayList<>()));
      if (row.attendee() != null) event.attendees().add(row.attendee());
    }
    return List.copyOf(events.values());
  }

  boolean canViewAll(UUID viewer) {
    return jdbc.sql("SELECT event_attendance_is_organizer(:viewer)")
        .param("viewer", viewer)
        .query(Boolean.class)
        .single();
  }

  Map<UUID, Integer> attendeeCounts(LocalDate date) {
    Map<UUID, Integer> counts = new HashMap<>();
    jdbc.sql(
            "SELECT occurrence_id, count(*) AS total FROM event_attendances "
                + "WHERE attendance_date = :date GROUP BY occurrence_id")
        .param("date", date)
        .query(
            row -> {
              counts.put(row.getObject("occurrence_id", UUID.class), row.getInt("total"));
            });
    return counts;
  }

  List<Attendee> forOccurrence(UUID occurrence, LocalDate date) {
    return jdbc.sql(
            """
        SELECT e.id AS employee_id, e.display_name, a.recorded_at, %s
        FROM event_attendances a
        JOIN employees e ON e.id = a.employee_id
        WHERE a.occurrence_id = :occurrence AND a.attendance_date = :date
        ORDER BY e.display_name, e.id
        """
                .formatted(DEPARTMENTS))
        .param("occurrence", occurrence)
        .param("date", date)
        .query((row, index) -> attendee(row))
        .list();
  }

  EventAttendanceExport exportForDay(UUID occurrence, LocalDate date) {
    return export("a.occurrence_id = :id AND a.attendance_date = :date", occurrence, date);
  }

  EventAttendanceExport exportForSeries(UUID series, LocalDate today) {
    return export(
        "o.series_id = :id AND a.attendance_date BETWEEN o.start_date AND LEAST(o.end_date, :date)",
        series,
        today);
  }

  private EventAttendanceExport export(String scope, UUID id, LocalDate date) {
    var employees =
        jdbc.sql(
                """
            SELECT e.id, e.display_name, %s
            FROM employees e
            WHERE e.active
            ORDER BY e.display_name, e.id
            """
                    .formatted(DEPARTMENTS))
            .query(
                (row, index) ->
                    new EventAttendanceExport.Employee(
                        row.getObject("id", UUID.class),
                        row.getString("display_name"),
                        departmentNames(row)))
            .list();
    Map<EventAttendanceExport.Day, Map<UUID, Instant>> receipts = new HashMap<>();
    jdbc.sql(
            """
            SELECT a.occurrence_id, a.attendance_date, a.employee_id, a.recorded_at
            FROM event_attendances a
            JOIN employees e ON e.id = a.employee_id AND e.active
            JOIN event_occurrences o ON o.id = a.occurrence_id
            WHERE %s
            """
                .formatted(scope))
        .param("id", id)
        .param("date", date)
        .query(
            row -> {
              var day =
                  new EventAttendanceExport.Day(
                      row.getObject("occurrence_id", UUID.class),
                      row.getObject("attendance_date", LocalDate.class));
              receipts
                  .computeIfAbsent(day, key -> new HashMap<>())
                  .put(
                      row.getObject("employee_id", UUID.class),
                      row.getObject("recorded_at", OffsetDateTime.class).toInstant());
            });
    return new EventAttendanceExport(employees, receipts);
  }

  private static Attendee attendee(ResultSet row) throws SQLException {
    return new Attendee(
        row.getObject("employee_id", UUID.class),
        row.getString("display_name"),
        departmentNames(row),
        row.getObject("recorded_at", OffsetDateTime.class).toInstant());
  }

  private static List<String> departmentNames(ResultSet row) throws SQLException {
    var departments = row.getArray("departments");
    try {
      return List.of((String[]) departments.getArray());
    } finally {
      departments.free();
    }
  }

  private record TeamRow(UUID id, String occurrence, String series, Attendee attendee) {}
}
