package jp.example.attendance.event;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

record EventAttendanceExport(List<Employee> employees, Map<Day, Map<UUID, Instant>> receipts) {
  List<EventAttendanceCsv.Row> forDay(UUID occurrenceId, LocalDate date) {
    var recorded = receipts.getOrDefault(new Day(occurrenceId, date), Map.of());
    var present = new ArrayList<EventAttendanceCsv.Row>();
    var absent = new ArrayList<EventAttendanceCsv.Row>();
    for (var employee : employees) {
      var time = recorded.get(employee.id());
      var row = new EventAttendanceCsv.Row(employee.displayName(), employee.departments(), time);
      (time == null ? absent : present).add(row);
    }
    present.addAll(absent);
    return present;
  }

  record Employee(UUID id, String displayName, List<String> departments) {}

  record Day(UUID occurrenceId, LocalDate date) {}
}
