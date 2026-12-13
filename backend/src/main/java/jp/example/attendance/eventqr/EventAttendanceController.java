package jp.example.attendance.eventqr;

import jp.example.attendance.eventqr.EventAttendanceService.Receipt;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class EventAttendanceController {
  private final EventAttendanceService service;

  EventAttendanceController(EventAttendanceService service) {
    this.service = service;
  }

  @PostMapping(path = "/api/v1/me/event-attendances", consumes = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<Receipt> record(
      @AuthenticationPrincipal Identity employee, @RequestBody Entry request) {
    var result = service.record(employee, text(request.occurrenceId()), text(request.qrToken()));
    return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
        .body(result.receipt());
  }

  @ExceptionHandler(EventAttendanceService.Rejected.class)
  ProblemDetail rejected(EventAttendanceService.Rejected error) {
    return switch (error.failure()) {
      case DENIED ->
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active employee is required.");
      case FORMAT ->
          ApiProblems.create(
              HttpStatus.BAD_REQUEST,
              "invalid_qr_format",
              "Provide a valid event ID and QR token.");
      case INVALID_QR ->
          ApiProblems.create(
              HttpStatus.GONE, "invalid_qr", "The QR is not valid for this occurrence.");
      case UNAVAILABLE ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_unavailable",
              "Event attendance is outside the event dates.");
    };
  }

  private static String text(JsonNode value) {
    return value != null && value.isString() ? value.stringValue() : null;
  }

  record Entry(JsonNode occurrenceId, JsonNode qrToken) {}
}
