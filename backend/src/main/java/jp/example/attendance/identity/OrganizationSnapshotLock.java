package jp.example.attendance.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Serialize identity resolution, roster changes and batch selection in the same schema. */
@Component
public final class OrganizationSnapshotLock {
  private final JdbcTemplate jdbc;

  public OrganizationSnapshotLock(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void acquire() {
    jdbc.execute(
        "SELECT pg_advisory_xact_lock(current_schema()::text::regnamespace::oid::int, 182845)");
  }
}
