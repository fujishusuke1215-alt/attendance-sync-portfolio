package jp.example.attendance.event;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class EventRepository {
  private final JdbcClient jdbc;
  private final EventSeriesLock seriesLock;

  EventRepository(JdbcClient jdbc, EventSeriesLock seriesLock) {
    this.jdbc = jdbc;
    this.seriesLock = seriesLock;
  }

  List<SeriesOccurrence> list() {
    return jdbc.sql(
            """
            SELECT s.id AS series_id, s.name AS series_name, s.edit_revision AS series_revision,
                   o.id, o.name, o.start_date, o.end_date, o.occurrence_number, o.edit_revision
            FROM event_series s LEFT JOIN event_occurrences o
              ON o.series_id = s.id AND o.hidden_at IS NULL
            WHERE s.hidden_at IS NULL
            ORDER BY s.name, s.id, o.start_date, o.id
            """)
        .query(
            (row, index) ->
                new SeriesOccurrence(
                    row.getObject("series_id", UUID.class),
                    row.getString("series_name"),
                    row.getLong("series_revision"),
                    row.getObject("id", UUID.class) == null ? null : occurrence(row)))
        .list();
  }

  UUID createSeries(String name, UUID actor) {
    UUID id = UUID.randomUUID();
    jdbc.sql("INSERT INTO event_series (id, name, created_by) VALUES (:id, :name, :actor)")
        .param("id", id)
        .param("name", name)
        .param("actor", actor)
        .update();
    return id;
  }

  Optional<SeriesOccurrence> findOccurrence(UUID occurrenceId) {
    return jdbc.sql(
            """
            SELECT s.id AS series_id, s.name AS series_name, s.edit_revision AS series_revision,
                   o.id, o.name, o.start_date, o.end_date, o.occurrence_number, o.edit_revision
            FROM event_occurrences o JOIN event_series s ON s.id = o.series_id
            WHERE o.id = :occurrenceId AND o.hidden_at IS NULL AND s.hidden_at IS NULL
            """)
        .param("occurrenceId", occurrenceId)
        .query(
            (row, index) ->
                new SeriesOccurrence(
                    row.getObject("series_id", UUID.class),
                    row.getString("series_name"),
                    row.getLong("series_revision"),
                    occurrence(row)))
        .optional();
  }

  Optional<Occurrence> addOccurrence(
      UUID seriesId, String name, LocalDate startDate, LocalDate endDate, UUID actor) {
    return jdbc.sql(
            """
            WITH next_number AS (
                UPDATE event_series
                SET last_occurrence_number = last_occurrence_number + 1
                WHERE id = :seriesId
                RETURNING id, last_occurrence_number
            )
            INSERT INTO event_occurrences
                (id, series_id, name, start_date, end_date, created_by, occurrence_number)
            SELECT :id, id, :name, :startDate, :endDate, :actor, last_occurrence_number
            FROM next_number
            RETURNING id, name, start_date, end_date, occurrence_number, edit_revision
            """)
        .param("id", UUID.randomUUID())
        .param("seriesId", seriesId)
        .param("name", name)
        .param("startDate", startDate)
        .param("endDate", endDate)
        .param("actor", actor)
        .query((row, index) -> occurrence(row))
        .optional();
  }

  boolean seriesExists(UUID seriesId) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM event_series WHERE id = :seriesId)")
        .param("seriesId", seriesId)
        .query(Boolean.class)
        .single();
  }

  Optional<EditableSeries> lockSeries(UUID id) {
    return jdbc.sql(
            """
            SELECT name, edit_revision, hidden_at IS NOT NULL AS hidden
            FROM event_series WHERE id = :id FOR NO KEY UPDATE
            """)
        .param("id", id)
        .query(
            (row, index) ->
                new EditableSeries(
                    row.getString("name"), row.getLong("edit_revision"), row.getBoolean("hidden")))
        .optional();
  }

  long updateSeriesName(UUID id, String name) {
    return jdbc.sql(
            """
        UPDATE event_series SET name = :name, edit_revision = edit_revision + 1
        WHERE id = :id RETURNING edit_revision
        """)
        .param("id", id)
        .param("name", name)
        .query(Long.class)
        .single();
  }

  Optional<EditableOccurrence> lockOccurrence(UUID id) {
    if (!seriesLock.shareForOccurrence(id)) return Optional.empty();
    return jdbc.sql(
            """
        SELECT o.id, o.name, o.start_date, o.end_date, o.occurrence_number, o.edit_revision,
               o.series_id, o.hidden_at IS NOT NULL AS hidden, s.hidden_at IS NOT NULL AS series_hidden
        FROM event_occurrences o JOIN event_series s ON s.id = o.series_id
        WHERE o.id = :id FOR NO KEY UPDATE OF o
        """)
        .param("id", id)
        .query(
            (row, index) ->
                new EditableOccurrence(
                    row.getObject("series_id", UUID.class),
                    occurrence(row),
                    row.getBoolean("hidden"),
                    row.getBoolean("series_hidden")))
        .optional();
  }

  Occurrence updateOccurrence(UUID id, String name, LocalDate startDate, LocalDate endDate) {
    return jdbc.sql(
            """
        UPDATE event_occurrences
        SET name = :name, start_date = :start, end_date = :end, edit_revision = edit_revision + 1
        WHERE id = :id
        RETURNING id, name, start_date, end_date, occurrence_number, edit_revision
        """)
        .param("id", id)
        .param("name", name)
        .param("start", startDate)
        .param("end", endDate)
        .query((row, index) -> occurrence(row))
        .single();
  }

  List<Occurrence> exportOccurrences(UUID seriesId, LocalDate today) {
    return jdbc.sql(
            """
            SELECT id, name, start_date, end_date, occurrence_number, edit_revision
            FROM event_occurrences
            WHERE series_id = :seriesId AND start_date <= :today
            ORDER BY occurrence_number
            """)
        .param("seriesId", seriesId)
        .param("today", today)
        .query((row, index) -> occurrence(row))
        .list();
  }

  private static Occurrence occurrence(ResultSet row) throws SQLException {
    return new Occurrence(
        row.getObject("id", UUID.class),
        row.getString("name"),
        row.getObject("start_date", LocalDate.class),
        row.getObject("end_date", LocalDate.class),
        row.getLong("occurrence_number"),
        row.getLong("edit_revision"));
  }

  record SeriesOccurrence(
      UUID seriesId, String seriesName, long seriesRevision, Occurrence occurrence) {}

  record Occurrence(
      UUID id,
      String name,
      LocalDate startDate,
      LocalDate endDate,
      long occurrenceNumber,
      long editRevision) {}

  record EditableSeries(String name, long editRevision, boolean hidden) {}

  record EditableOccurrence(
      UUID seriesId, Occurrence occurrence, boolean hidden, boolean seriesHidden) {}
}
