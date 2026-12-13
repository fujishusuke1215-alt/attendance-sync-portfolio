package jp.example.attendance.event;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EventSeriesLock {
  private final JdbcClient jdbc;

  EventSeriesLock(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Call within the transaction before locking the occurrence. */
  public boolean shareForOccurrence(UUID occurrenceId) {
    return jdbc.sql(
            """
            SELECT 1 FROM event_series
            WHERE id = (SELECT series_id FROM event_occurrences WHERE id = :occurrenceId)
            FOR SHARE
            """)
        .param("occurrenceId", occurrenceId)
        .query(Integer.class)
        .optional()
        .isPresent();
  }
}
