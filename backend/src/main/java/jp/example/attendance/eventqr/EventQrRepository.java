package jp.example.attendance.eventqr;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.event.EventSeriesLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class EventQrRepository {
  private static final String OCCURRENCE =
      """
      SELECT o.id, o.name, s.name AS series_name, o.start_date, o.end_date,
             o.hidden_at IS NOT NULL AS hidden, s.hidden_at IS NOT NULL AS series_hidden
      FROM event_occurrences o JOIN event_series s ON s.id = o.series_id
      WHERE o.id = :occurrenceId
      """;
  private final JdbcClient jdbc;
  private final EventSeriesLock seriesLock;

  EventQrRepository(JdbcClient jdbc, EventSeriesLock seriesLock) {
    this.jdbc = jdbc;
    this.seriesLock = seriesLock;
  }

  Optional<Occurrence> occurrence(UUID id) {
    return selectOccurrence(id, OCCURRENCE);
  }

  Optional<Occurrence> lockForChange(UUID id) {
    return lockOccurrence(id, " FOR NO KEY UPDATE OF o");
  }

  Optional<Occurrence> shareForReceipt(UUID id) {
    return lockOccurrence(id, " FOR SHARE OF o");
  }

  private Optional<Occurrence> lockOccurrence(UUID id, String lock) {
    if (!seriesLock.shareForOccurrence(id)) return Optional.empty();
    // Read the series flag in a new statement after any series state change has committed.
    return selectOccurrence(id, OCCURRENCE + lock);
  }

  private Optional<Occurrence> selectOccurrence(UUID id, String query) {
    return jdbc.sql(query)
        .param("occurrenceId", id)
        .query(
            (row, index) ->
                new Occurrence(
                    row.getObject("id", UUID.class),
                    row.getString("name"),
                    row.getString("series_name"),
                    row.getObject("start_date", LocalDate.class),
                    row.getObject("end_date", LocalDate.class),
                    row.getBoolean("hidden"),
                    row.getBoolean("series_hidden")))
        .optional();
  }

  Optional<Current> current(UUID id) {
    return jdbc.sql("SELECT revision, nonce, issued_at FROM event_qrs WHERE occurrence_id = :id")
        .param("id", id)
        .query(
            (row, index) ->
                new Current(
                    row.getLong("revision"),
                    row.getObject("nonce", UUID.class),
                    row.getObject("issued_at", OffsetDateTime.class).toInstant()))
        .optional();
  }

  Current advance(UUID id, long revision) {
    UUID nonce = UUID.randomUUID();
    Instant issuedAt =
        jdbc.sql(
                """
            INSERT INTO event_qrs (occurrence_id, revision, nonce)
            VALUES (:id, :revision, :nonce)
            ON CONFLICT (occurrence_id) DO UPDATE
            SET revision = EXCLUDED.revision, nonce = EXCLUDED.nonce,
                issued_at = EXCLUDED.issued_at
            RETURNING issued_at
            """)
            .param("id", id)
            .param("revision", revision)
            .param("nonce", nonce)
            .query(OffsetDateTime.class)
            .single()
            .toInstant();
    return new Current(revision, nonce, issuedAt);
  }

  void revoke(UUID id) {
    jdbc.sql("UPDATE event_qrs SET nonce = NULL WHERE occurrence_id = :id AND nonce IS NOT NULL")
        .param("id", id)
        .update();
  }

  void auditDenialIfKnown(UUID id, UUID actor, String action) {
    // Pending identities have no employee row. Both foreign keys must exist to audit a denial.
    jdbc.sql(
            """
        INSERT INTO event_qr_audit (occurrence_id, actor_id, action, outcome)
        SELECT o.id, e.id, :action, 'denied' FROM event_occurrences o
        JOIN employees e ON e.id = :actor WHERE o.id = :id
        """)
        .param("id", id)
        .param("actor", actor)
        .param("action", action)
        .update();
  }

  void revokeSeries(UUID id) {
    jdbc.sql(
            """
            UPDATE event_qrs q SET nonce = NULL
            FROM event_occurrences o
            WHERE o.series_id = :id AND o.id = q.occurrence_id AND q.nonce IS NOT NULL
            """)
        .param("id", id)
        .update();
  }

  void audit(UUID id, UUID actor, String action, String outcome, Long revision) {
    jdbc.sql(
            """
            INSERT INTO event_qr_audit (occurrence_id, actor_id, action, outcome, revision)
            VALUES (:id, :actor, :action, :outcome, :revision)
            """)
        .param("id", id)
        .param("actor", actor)
        .param("action", action)
        .param("outcome", outcome)
        .param("revision", revision, java.sql.Types.BIGINT)
        .update();
  }

  List<AuditEntry> audit(UUID id) {
    return jdbc.sql(
            """
            SELECT a.id, a.actor_id, e.display_name, a.occurred_at, a.action, a.outcome, a.revision
            FROM event_qr_audit a JOIN employees e ON e.id = a.actor_id
            WHERE a.occurrence_id = :id
            ORDER BY a.id DESC LIMIT 25
            """)
        .param("id", id)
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

  record Occurrence(
      UUID id,
      String name,
      String seriesName,
      LocalDate startDate,
      LocalDate endDate,
      boolean hidden,
      @JsonIgnore boolean seriesHidden) {
    boolean unavailable() {
      return hidden || seriesHidden;
    }

    boolean acceptsOn(LocalDate date) {
      return !date.isBefore(startDate) && !date.isAfter(endDate);
    }
  }

  record Current(long revision, UUID nonce, Instant issuedAt) {
    boolean active() {
      return nonce != null;
    }
  }

  record AuditEntry(
      String id,
      UUID actorId,
      String actorName,
      Instant occurredAt,
      String action,
      String outcome,
      String revision) {}
}
