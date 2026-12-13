package jp.example.attendance.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.admin.PermissionModels.Department;
import jp.example.attendance.admin.PermissionModels.Directory;
import jp.example.attendance.admin.PermissionModels.Employee;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PermissionRepository {
  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  PermissionRepository(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  boolean hasOtherAdministrator(UUID employeeId) {
    return jdbc.sql(
            """
            SELECT EXISTS (
                SELECT 1 FROM employee_administrators a
                JOIN employees e ON e.id = a.employee_id AND e.active
                WHERE a.employee_id <> :employeeId
            )
            """)
        .param("employeeId", employeeId)
        .query(Boolean.class)
        .single();
  }

  Optional<Boolean> employeeActive(UUID id) {
    return jdbc.sql("SELECT active FROM employees WHERE id = :id")
        .param("id", id)
        .query(Boolean.class)
        .optional();
  }

  boolean isDepartment(String id) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM departments WHERE id = :id)")
        .param("id", id)
        .query(Boolean.class)
        .single();
  }

  Directory directory(UUID actor) {
    var employees =
        jdbc.sql(
                """
                SELECT e.id, e.display_name, a.employee_id IS NOT NULL AS administrator,
                       o.employee_id IS NOT NULL AS event_organizer,
                       ARRAY(SELECT g.department_id FROM department_view_grants g
                             WHERE g.viewer_id = e.id ORDER BY g.department_id) AS grants,
                       ARRAY(SELECT g.department_id FROM department_sync_view_grants g
                             WHERE g.viewer_id = e.id ORDER BY g.department_id) AS organization_grants
                FROM employees e
                LEFT JOIN employee_administrators a ON a.employee_id = e.id
                LEFT JOIN event_organizers o ON o.employee_id = e.id
                WHERE e.active
                ORDER BY e.display_name, e.id
                """)
            .query(
                (row, index) ->
                    new Employee(
                        row.getObject("id", UUID.class),
                        row.getString("display_name"),
                        row.getBoolean("administrator"),
                        row.getBoolean("event_organizer"),
                        grants(row, "grants"),
                        grants(row, "organization_grants")))
            .list();
    var departments =
        jdbc.sql("SELECT id, display_name, parent_id FROM departments ORDER BY display_name, id")
            .query(Department.class)
            .list();
    return new Directory(actor, employees, departments);
  }

  private static List<String> grants(ResultSet row, String column) throws SQLException {
    var grants = row.getArray(column);
    try {
      return List.of((String[]) grants.getArray());
    } finally {
      grants.free();
    }
  }

  boolean changeAdministrator(UUID target, boolean grant) {
    String sql =
        grant
            ? "INSERT INTO employee_administrators (employee_id) VALUES (:target) ON CONFLICT DO"
                + " NOTHING"
            : "DELETE FROM employee_administrators WHERE employee_id = :target";
    return jdbc.sql(sql).param("target", target).update() == 1;
  }

  boolean changeViewGrant(UUID target, String department, boolean grant) {
    String sql =
        grant
            ? """
            INSERT INTO department_view_grants (viewer_id, department_id)
            VALUES (:target, :department) ON CONFLICT DO NOTHING
            """
            : """
            DELETE FROM department_view_grants
            WHERE viewer_id = :target AND department_id = :department
            """;
    return jdbc.sql(sql).param("target", target).param("department", department).update() == 1;
  }

  boolean changeEventOrganizer(UUID target, boolean grant) {
    String sql =
        grant
            ? "INSERT INTO event_organizers (employee_id) VALUES (:target) ON CONFLICT DO NOTHING"
            : "DELETE FROM event_organizers WHERE employee_id = :target";
    return jdbc.sql(sql).param("target", target).update() == 1;
  }
}
