package jp.example.attendance.event;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import jp.example.attendance.web.AttendanceDates;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/event-attendance")
class EventAttendanceViewController {
  private static final MediaType CSV = MediaType.parseMediaType("text/csv;charset=UTF-8");
  private final EventAttendanceViewService service;
  private final Clock clock;

  EventAttendanceViewController(EventAttendanceViewService service, Clock clock) {
    this.service = service;
    this.clock = clock;
  }

  @GetMapping("/series")
  EventAttendanceView.Catalog catalog(@AuthenticationPrincipal Identity actor) {
    return service.catalog(actor.employeeId(), AttendanceDates.today(clock));
  }

  @GetMapping("/occurrences/{occurrenceId}")
  EventAttendanceView.Daily day(
      @AuthenticationPrincipal Identity actor,
      @PathVariable("occurrenceId") UUID id,
      @RequestParam(name = "date", required = false) String date) {
    return service.day(
        actor.employeeId(), id, AttendanceDates.throughToday(date, AttendanceDates.today(clock)));
  }

  @GetMapping("/occurrences/{occurrenceId}/export")
  ResponseEntity<byte[]> export(
      @AuthenticationPrincipal Identity actor,
      @PathVariable("occurrenceId") UUID id,
      @RequestParam(name = "date", required = false) String date) {
    var selected = AttendanceDates.throughToday(date, AttendanceDates.today(clock));
    byte[] body = EventAttendanceCsv.format(service.exportRows(actor.employeeId(), id, selected));
    String filename =
        "event-attendance-" + id + "-" + DateTimeFormatter.BASIC_ISO_DATE.format(selected) + ".csv";
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(CSV)
        .header(HttpHeaders.CONTENT_DISPOSITION, attachment(filename))
        .body(body);
  }

  @GetMapping("/series/{seriesId}/export")
  void exportSeries(
      @AuthenticationPrincipal Identity actor,
      @PathVariable("seriesId") UUID id,
      HttpServletResponse response)
      throws IOException {
    var today = AttendanceDates.today(clock);
    var report = service.exportSeries(actor.employeeId(), id, today);
    response.setContentType(CSV.toString());
    response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
    response.setHeader(
        HttpHeaders.CONTENT_DISPOSITION, attachment("event-attendance-series-" + id + ".csv"));
    EventAttendanceCsv.writeSeries(report, today, response.getOutputStream());
  }

  private static String attachment(String filename) {
    return ContentDisposition.attachment().filename(filename).build().toString();
  }

  @ExceptionHandler(EventAttendanceViewService.Rejected.class)
  ProblemDetail rejected(EventAttendanceViewService.Rejected error) {
    return switch (error.reason()) {
      case DENIED ->
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active event organizer is required.");
      case MISSING ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND,
              "event_occurrence_not_found",
              "The event occurrence was not found.");
      case SERIES_MISSING ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND, "event_series_not_found", "The event series was not found.");
      case OUTSIDE_PERIOD ->
          ApiProblems.create(
              HttpStatus.BAD_REQUEST,
              "invalid_event_date",
              "Choose a date within the event period.");
    };
  }
}
