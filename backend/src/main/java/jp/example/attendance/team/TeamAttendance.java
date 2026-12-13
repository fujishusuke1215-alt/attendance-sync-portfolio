package jp.example.attendance.team;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import jp.example.attendance.event.EventAttendanceView;

record TeamAttendance(LocalDate date, List<Member> members, List<EventAttendanceView> events) {
  record Member(
      UUID employeeId,
      String displayName,
      List<String> departments,
      String status,
      Instant checkedAt) {}
}
