package jp.example.attendance.identity;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class AdministratorAccess {
  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  AdministratorAccess(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  public boolean allows(UUID employeeId) {
    return jdbc.sql(
            """
            SELECT EXISTS (
                SELECT 1 FROM employee_administrators a
                JOIN employees e ON e.id = a.employee_id AND e.active
                WHERE a.employee_id = :employeeId
            )
            """)
        .param("employeeId", employeeId)
        .query(Boolean.class)
        .single();
  }

  public void lockAssignmentsForRead() {
    // Wait for permission changes and prevent revocation until the authorized write commits.
    template.execute("LOCK TABLE employee_administrators IN SHARE MODE");
  }

  public void lockAssignmentsForChange() {
    // Permission changes and employee deactivation share this lock before checking the final admin.
    template.execute("LOCK TABLE employee_administrators IN SHARE ROW EXCLUSIVE MODE");
  }
}
