package jp.example.attendance.event;

import java.sql.Types;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class EventEditAudit {
  private final JdbcClient jdbc;

  EventEditAudit(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  void series(UUID actor, UUID series, String before, String after) {
    record(actor, series, null, new Fields(before, null, null), new Fields(after, null, null));
  }

  void occurrence(
      UUID actor,
      UUID series,
      EventRepository.Occurrence before,
      EventRepository.Occurrence after) {
    record(actor, series, before.id(), Fields.of(before), Fields.of(after));
  }

  private void record(UUID actor, UUID series, UUID occurrence, Fields before, Fields after) {
    jdbc.sql(
            """
        INSERT INTO event_edit_audit
            (actor_id, series_id, occurrence_id, previous_name, new_name,
             previous_start_date, previous_end_date, new_start_date, new_end_date)
        VALUES (:actor, :series, :occurrence, :oldName, :newName,
                :oldStart, :oldEnd, :newStart, :newEnd)
        """)
        .param("actor", actor)
        .param("series", series)
        .param("occurrence", occurrence, Types.OTHER)
        .param("oldName", before.name())
        .param("newName", after.name())
        .param("oldStart", before.start(), Types.DATE)
        .param("oldEnd", before.end(), Types.DATE)
        .param("newStart", after.start(), Types.DATE)
        .param("newEnd", after.end(), Types.DATE)
        .update();
  }

  private record Fields(String name, LocalDate start, LocalDate end) {
    static Fields of(EventRepository.Occurrence occurrence) {
      return new Fields(occurrence.name(), occurrence.startDate(), occurrence.endDate());
    }
  }
}
