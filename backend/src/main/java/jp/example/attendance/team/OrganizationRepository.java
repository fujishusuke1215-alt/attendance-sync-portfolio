package jp.example.attendance.team;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class OrganizationRepository {
  private final JdbcClient jdbc;

  OrganizationRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  Optional<EmployeeProfile> profile(UUID employeeId) {
    return jdbc.sql(
            """
        SELECT CASE WHEN identity.state = 'pending' THEN identity.display_name ELSE e.display_name END
                   AS display_name,
               COALESCE(EXISTS (SELECT 1 FROM employee_administrators a WHERE a.employee_id = e.id), false)
                   AS administrator,
               COALESCE(EXISTS (SELECT 1 FROM attendance_viewable_departments(e.id)), false)
                   AS can_view_team_attendance,
               COALESCE(event_attendance_is_organizer(e.id), false) AS can_view_event_attendance,
               CASE WHEN identity.state = 'pending' THEN 'pending'
                    WHEN identity.state = 'linked' THEN 'linked'
                    ELSE 'demo' END AS zac_status
        FROM (SELECT CAST(:employeeId AS uuid) AS id) requested
        LEFT JOIN employee_external_identities identity
          ON identity.id = requested.id OR identity.employee_id = requested.id
        LEFT JOIN employees e
          ON e.id = COALESCE(identity.employee_id, requested.id)
        WHERE (e.id IS NOT NULL AND e.active) OR identity.state = 'pending'
        """)
        .param("employeeId", employeeId)
        .query(
            (row, index) ->
                new EmployeeProfile(
                    row.getString("display_name"),
                    row.getBoolean("administrator"),
                    row.getBoolean("can_view_team_attendance"),
                    row.getBoolean("can_view_event_attendance"),
                    row.getString("zac_status")))
        .optional();
  }

  boolean hasAttendanceScope(UUID viewerId) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM attendance_viewable_departments(:viewerId))")
        .param("viewerId", viewerId)
        .query(Boolean.class)
        .single();
  }

  List<TeamAttendance.Member> attendance(UUID viewerId, LocalDate date) {
    return jdbc.sql(
            """
        WITH members AS (
            SELECT membership.employee_id,
                   array_agg(DISTINCT d.display_name ORDER BY d.display_name) AS departments
            FROM attendance_viewable_memberships(:viewerId) membership
            JOIN departments d ON d.id = membership.department_id
            GROUP BY membership.employee_id
        )
        SELECT e.id, e.display_name, members.departments, check_in.checked_at
        FROM members
        JOIN employees e ON e.id = members.employee_id
        LEFT JOIN attendance_check_ins check_in
          ON check_in.employee_id = members.employee_id AND check_in.attendance_date = :date
        ORDER BY e.display_name, e.id
        """)
        .param("viewerId", viewerId)
        .param("date", date)
        .query(
            (row, index) -> {
              var departments = row.getArray("departments");
              List<String> names;
              try {
                names = List.of((String[]) departments.getArray());
              } finally {
                departments.free();
              }
              var stored = row.getObject("checked_at", OffsetDateTime.class);
              Instant checkedAt = stored == null ? null : stored.toInstant();
              return new TeamAttendance.Member(
                  row.getObject("id", UUID.class),
                  row.getString("display_name"),
                  names,
                  checkedAt == null ? "not_yet" : "checked_in",
                  checkedAt);
            })
        .list();
  }

  record EmployeeProfile(
      String displayName,
      boolean administrator,
      boolean canViewTeamAttendance,
      boolean canViewEventAttendance,
      String zacStatus) {}
}
