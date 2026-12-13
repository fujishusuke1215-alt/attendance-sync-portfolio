package jp.example.attendance.eventqr;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class EventVisibilityRepository {
  private final JdbcClient jdbc;

  EventVisibilityRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  List<HiddenOccurrence> hidden() {
    return jdbc.sql(
            """
        SELECT o.id, s.name AS series_name, o.name, o.occurrence_number,
               o.start_date, o.end_date, o.hidden_at
        FROM event_occurrences o JOIN event_series s ON s.id = o.series_id
        WHERE o.hidden_at IS NOT NULL AND s.hidden_at IS NULL
        ORDER BY o.hidden_at DESC, o.id
        """)
        .query(
            (row, index) ->
                new HiddenOccurrence(
                    row.getObject("id", UUID.class),
                    row.getString("series_name"),
                    row.getString("name"),
                    row.getLong("occurrence_number"),
                    row.getObject("start_date", LocalDate.class),
                    row.getObject("end_date", LocalDate.class),
                    row.getObject("hidden_at", OffsetDateTime.class).toInstant()))
        .list();
  }

  List<HiddenSeries> hiddenSeries() {
    return jdbc.sql(
            """
            SELECT id, name, hidden_at FROM event_series
            WHERE hidden_at IS NOT NULL ORDER BY hidden_at DESC, id
            """)
        .query(
            (row, index) ->
                new HiddenSeries(
                    row.getObject("id", UUID.class),
                    row.getString("name"),
                    row.getObject("hidden_at", OffsetDateTime.class).toInstant()))
        .list();
  }

  Optional<Boolean> lockSeries(UUID id) {
    return jdbc.sql(
            """
            SELECT hidden_at IS NOT NULL FROM event_series WHERE id = :id FOR NO KEY UPDATE
            """)
        .param("id", id)
        .query(Boolean.class)
        .optional();
  }

  void setSeriesHidden(UUID id, boolean hide) {
    jdbc.sql(
            """
            UPDATE event_series
            SET hidden_at = CASE WHEN :hide THEN clock_timestamp() ELSE NULL END,
                edit_revision = edit_revision + 1
            WHERE id = :id
            """)
        .param("id", id)
        .param("hide", hide)
        .update();
    jdbc.sql(
            """
            UPDATE event_occurrences SET edit_revision = edit_revision + 1 WHERE series_id = :id
            """)
        .param("id", id)
        .update();
  }

  void auditSeries(UUID id, UUID actor, String action) {
    jdbc.sql(
            """
            INSERT INTO event_series_visibility_audit (series_id, actor_id, action)
            VALUES (:id, :actor, :action)
            """)
        .param("id", id)
        .param("actor", actor)
        .param("action", action)
        .update();
  }

  void setHidden(UUID id, boolean hide) {
    jdbc.sql(
            """
        UPDATE event_occurrences
        SET hidden_at = CASE WHEN :hide THEN clock_timestamp() ELSE NULL END,
            edit_revision = edit_revision + 1
        WHERE id = :id
        """)
        .param("id", id)
        .param("hide", hide)
        .update();
  }

  void audit(UUID occurrenceId, UUID actor, String action) {
    jdbc.sql(
            """
        INSERT INTO event_occurrence_visibility_audit (occurrence_id, actor_id, action)
        VALUES (:occurrence, :actor, :action)
        """)
        .param("occurrence", occurrenceId)
        .param("actor", actor)
        .param("action", action)
        .update();
  }

  record HiddenOccurrence(
      UUID id,
      String seriesName,
      String name,
      long occurrenceNumber,
      LocalDate startDate,
      LocalDate endDate,
      Instant hiddenAt) {}

  record HiddenSeries(UUID id, String name, Instant hiddenAt) {}
}
