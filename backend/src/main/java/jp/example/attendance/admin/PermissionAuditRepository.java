package jp.example.attendance.admin;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import jp.example.attendance.admin.PermissionModels.Action;
import jp.example.attendance.admin.PermissionModels.AuditEntry;
import jp.example.attendance.admin.PermissionModels.Outcome;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PermissionAuditRepository {
  private final JdbcClient jdbc;

  PermissionAuditRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  void append(UUID actor, Action action, Outcome outcome, UUID target, String department) {
    jdbc.sql(
            """
            INSERT INTO permission_audit (actor_id, action, outcome, target_employee_id, department_id)
            VALUES (:actor, :action, :outcome, :target, :department)
            """)
        .param("actor", actor)
        .param("action", action.code())
        .param("outcome", outcome.code())
        .param("target", target)
        .param("department", department)
        .update();
  }

  List<AuditEntry> entriesBefore(Long before, int limit) {
    return jdbc.sql(
            """
            SELECT a.id, a.occurred_at, a.actor_id, actor.display_name AS actor_name,
                   a.target_employee_id, target.display_name AS target_name,
                   a.department_id, d.display_name AS department_name, a.action, a.outcome
            FROM permission_audit a
            LEFT JOIN employees actor ON actor.id = a.actor_id
            LEFT JOIN employees target ON target.id = a.target_employee_id
            LEFT JOIN departments d ON d.id = a.department_id
            WHERE CAST(:before AS bigint) IS NULL OR a.id < :before
            ORDER BY a.id DESC LIMIT :limit
            """)
        .param("before", before, Types.BIGINT)
        .param("limit", limit)
        .query(
            (row, index) ->
                new AuditEntry(
                    row.getString("id"),
                    row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                    row.getObject("actor_id", UUID.class),
                    row.getString("actor_name"),
                    row.getObject("target_employee_id", UUID.class),
                    row.getString("target_name"),
                    row.getString("department_id"),
                    row.getString("department_name"),
                    row.getString("action"),
                    row.getString("outcome")))
        .list();
  }
}
