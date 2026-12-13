package jp.example.attendance.team;

import java.time.Clock;
import java.time.LocalDate;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import jp.example.attendance.web.AttendanceDates;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TeamAttendanceController {
  private final TeamAttendanceService service;
  private final Clock clock;

  TeamAttendanceController(TeamAttendanceService service, Clock clock) {
    this.service = service;
    this.clock = clock;
  }

  @GetMapping("/api/v1/me")
  OrganizationRepository.EmployeeProfile me(@AuthenticationPrincipal Identity identity) {
    return service
        .profile(identity.employeeId())
        .orElseThrow(TeamAttendanceController::accessDenied);
  }

  @GetMapping("/api/v1/team-attendance")
  TeamAttendance attendance(
      @AuthenticationPrincipal Identity identity,
      @RequestParam(name = "date", required = false) String date) {
    LocalDate today = AttendanceDates.today(clock);
    LocalDate selected = date == null ? today : AttendanceDates.throughToday(date, today);
    return service
        .attendance(identity.employeeId(), selected)
        .orElseThrow(TeamAttendanceController::accessDenied);
  }

  private static ErrorResponseException accessDenied() {
    return problem(
        HttpStatus.FORBIDDEN, "access_denied", "The employee has no access to this resource.");
  }

  private static ErrorResponseException problem(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, ApiProblems.create(status, code, detail), null);
  }
}
