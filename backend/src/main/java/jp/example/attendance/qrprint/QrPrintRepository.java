package jp.example.attendance.qrprint;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.event.EventSeriesLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class QrPrintRepository {
  private final JdbcClient jdbc;
  private final EventSeriesLock seriesLock;

  QrPrintRepository(JdbcClient jdbc, EventSeriesLock seriesLock) {
    this.jdbc = jdbc;
    this.seriesLock = seriesLock;
  }

  Optional<Visibility> visibility(UUID occurrenceId, boolean lock) {
    if (lock && !seriesLock.shareForOccurrence(occurrenceId)) return Optional.empty();
    String sql =
        """
        SELECT o.hidden_at IS NOT NULL AS hidden, s.hidden_at IS NOT NULL AS series_hidden,
               o.start_date, o.end_date
        FROM event_occurrences o JOIN event_series s ON s.id = o.series_id
        WHERE o.id = :id
        """;
    return jdbc.sql(lock ? sql + " FOR SHARE OF o" : sql)
        .param("id", occurrenceId)
        .query(
            (row, index) ->
                new Visibility(
                    row.getBoolean("hidden"),
                    row.getBoolean("series_hidden"),
                    row.getObject("start_date", LocalDate.class),
                    row.getObject("end_date", LocalDate.class)))
        .optional();
  }

  Optional<Saved> find(UUID occurrenceId) {
    return jdbc.sql(
            """
            SELECT revision, width_px, height_px, headline, guidance, qr_x, qr_y, qr_percent,
                   background_id, background_zoom, background_x, background_y
            FROM qr_print_designs WHERE occurrence_id IS NOT DISTINCT FROM CAST(:id AS uuid)
            """)
        .param("id", occurrenceId, Types.OTHER)
        .query(
            (row, index) ->
                new Saved(
                    row.getLong("revision"),
                    new QrPrintDesign(
                        row.getInt("width_px"),
                        row.getInt("height_px"),
                        row.getString("headline"),
                        row.getString("guidance"),
                        row.getInt("qr_x"),
                        row.getInt("qr_y"),
                        row.getInt("qr_percent"),
                        row.getObject("background_id", UUID.class),
                        row.getInt("background_zoom"),
                        row.getInt("background_x"),
                        row.getInt("background_y"))))
        .optional();
  }

  Optional<Long> save(UUID occurrence, UUID actor, long expected, QrPrintDesign design) {
    return jdbc.sql(
            """
            INSERT INTO qr_print_designs
              (occurrence_id, revision, width_px, height_px, headline, guidance,
               qr_x, qr_y, qr_percent, updated_by, background_id, background_zoom, background_x, background_y)
            SELECT :id, 1, :width, :height, :headline, :guidance, :x, :y, :percent, :actor, :background, :zoom, :focusX, :focusY
            WHERE :expected = 0 OR EXISTS (
              SELECT 1 FROM qr_print_designs
              WHERE occurrence_id IS NOT DISTINCT FROM CAST(:id AS uuid) AND revision = :expected
            )
            ON CONFLICT (occurrence_id) DO UPDATE
            SET revision = qr_print_designs.revision + 1,
                width_px = EXCLUDED.width_px, height_px = EXCLUDED.height_px,
                headline = EXCLUDED.headline, guidance = EXCLUDED.guidance,
                qr_x = EXCLUDED.qr_x, qr_y = EXCLUDED.qr_y, qr_percent = EXCLUDED.qr_percent,
                background_id = EXCLUDED.background_id, background_zoom = EXCLUDED.background_zoom,
                background_x = EXCLUDED.background_x, background_y = EXCLUDED.background_y,
                updated_by = EXCLUDED.updated_by, updated_at = clock_timestamp()
            WHERE qr_print_designs.revision = :expected
            RETURNING revision
            """)
        .param("id", occurrence, Types.OTHER)
        .param("actor", actor)
        .param("expected", expected)
        .param("width", design.width())
        .param("height", design.height())
        .param("headline", design.headline())
        .param("guidance", design.guidance())
        .param("x", design.qrX())
        .param("y", design.qrY())
        .param("percent", design.qrPercent())
        .param("background", design.backgroundId(), Types.OTHER)
        .param("zoom", design.backgroundZoom())
        .param("focusX", design.backgroundX())
        .param("focusY", design.backgroundY())
        .query(Long.class)
        .optional();
  }

  List<Background> backgrounds() {
    return jdbc.sql(
            "SELECT id, name, width_px, height_px FROM qr_print_backgrounds ORDER BY name, id")
        .query(
            (row, index) ->
                new Background(
                    row.getObject("id", UUID.class),
                    row.getString("name"),
                    row.getInt("width_px"),
                    row.getInt("height_px")))
        .list();
  }

  Optional<BackgroundImage> image(UUID id) {
    return jdbc.sql("SELECT content_type, image_bytes FROM qr_print_backgrounds WHERE id = :id")
        .param("id", id)
        .query(
            (row, index) ->
                new BackgroundImage(row.getString("content_type"), row.getBytes("image_bytes")))
        .optional();
  }

  boolean lockBackground(UUID id, boolean forDeletion) {
    String lock = forDeletion ? " FOR UPDATE" : " FOR KEY SHARE";
    return jdbc.sql("SELECT id FROM qr_print_backgrounds WHERE id = :id" + lock)
        .param("id", id)
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  List<BackgroundUsage> backgroundUsages(UUID id) {
    return jdbc.sql(
            """
            SELECT s.name AS series_name, o.name AS occurrence_name, o.occurrence_number,
                   s.hidden_at IS NOT NULL AS series_hidden,
                   o.hidden_at IS NOT NULL AS occurrence_hidden
            FROM qr_print_designs d
            LEFT JOIN event_occurrences o ON o.id = d.occurrence_id
            LEFT JOIN event_series s ON s.id = o.series_id
            WHERE d.background_id = :id
            ORDER BY s.name NULLS FIRST, o.occurrence_number, o.id
            """)
        .param("id", id)
        .query(
            (row, index) ->
                new BackgroundUsage(
                    row.getString("series_name"),
                    row.getString("occurrence_name"),
                    row.getString("occurrence_number"),
                    row.getBoolean("series_hidden"),
                    row.getBoolean("occurrence_hidden")))
        .list();
  }

  void deleteBackground(UUID id) {
    jdbc.sql("DELETE FROM qr_print_backgrounds WHERE id = :id").param("id", id).update();
  }

  record BackgroundUsage(
      String seriesName,
      String occurrenceName,
      String occurrenceNumber,
      boolean seriesHidden,
      boolean occurrenceHidden) {}

  void addBackground(Background image, String contentType, byte[] bytes, UUID actor) {
    jdbc.sql(
            """
        INSERT INTO qr_print_backgrounds (id, name, width_px, height_px, content_type, image_bytes, created_by)
        VALUES (:id, :name, :width, :height, :type, :bytes, :actor)
        """)
        .param("id", image.id())
        .param("name", image.name())
        .param("width", image.width())
        .param("height", image.height())
        .param("type", contentType)
        .param("bytes", bytes)
        .param("actor", actor)
        .update();
  }

  record Background(UUID id, String name, int width, int height) {}

  record BackgroundImage(String contentType, byte[] bytes) {}

  record Visibility(boolean hidden, boolean seriesHidden, LocalDate startDate, LocalDate endDate) {}

  record Saved(long revision, QrPrintDesign design) {}
}
