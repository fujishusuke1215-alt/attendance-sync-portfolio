package jp.example.attendance.checkinqr;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class CheckInQrRepository {
  private static final String CURRENT =
      "SELECT revision, nonce, issued_at FROM attendance_qr WHERE singleton";
  private final JdbcClient jdbc;

  CheckInQrRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  Current current() {
    return jdbc.sql(CURRENT).query(CheckInQrRepository::mapCurrent).single();
  }

  Current shareForCheckIn() {
    return jdbc.sql(CURRENT + " FOR SHARE").query(CheckInQrRepository::mapCurrent).single();
  }

  Current lockForChange() {
    return jdbc.sql(CURRENT + " FOR UPDATE").query(CheckInQrRepository::mapCurrent).single();
  }

  Current advance(UUID nonce) {
    return jdbc.sql(
            """
            UPDATE attendance_qr
            SET revision = revision + 1, nonce = :nonce, issued_at = clock_timestamp()
            WHERE singleton
            RETURNING revision, nonce, issued_at
            """)
        .param("nonce", nonce)
        .query(CheckInQrRepository::mapCurrent)
        .single();
  }

  void audit(UUID actor, String action, String outcome, Long revision) {
    jdbc.sql(
            """
            INSERT INTO attendance_qr_audit (actor_id, action, outcome, revision)
            VALUES (:actor, :action, :outcome, :revision)
            """)
        .param("actor", actor)
        .param("action", action)
        .param("outcome", outcome)
        .param("revision", revision, Types.BIGINT)
        .update();
  }

  List<AuditEntry> recentAudit() {
    return jdbc.sql(
            """
            SELECT a.id, a.actor_id,
                   CASE WHEN a.actor_id = '00000000-0000-4000-8000-000000000099'::uuid
                        THEN 'ブラウザーデモの体験開始' ELSE e.display_name END AS display_name,
                   a.occurred_at, a.action, a.outcome, a.revision
            FROM attendance_qr_audit a
            LEFT JOIN employees e ON e.id = a.actor_id
            ORDER BY a.id DESC LIMIT 25
            """)
        .query(
            (row, index) ->
                new AuditEntry(
                    row.getString("id"),
                    row.getObject("actor_id", UUID.class),
                    row.getString("display_name"),
                    row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                    row.getString("action"),
                    row.getString("outcome"),
                    row.getString("revision")))
        .list();
  }

  private static Current mapCurrent(ResultSet row, int index) throws SQLException {
    var time = row.getObject("issued_at", OffsetDateTime.class);
    return new Current(
        row.getLong("revision"),
        row.getObject("nonce", UUID.class),
        time == null ? null : time.toInstant());
  }

  record Current(long revision, UUID nonce, Instant issuedAt) {}

  record AuditEntry(
      String id,
      UUID actorId,
      String actorName,
      Instant occurredAt,
      String action,
      String outcome,
      String revision) {}
}
