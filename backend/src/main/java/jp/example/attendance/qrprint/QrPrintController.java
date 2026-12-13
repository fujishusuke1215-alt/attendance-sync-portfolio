package jp.example.attendance.qrprint;

import java.util.UUID;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class QrPrintController {
  private static final String OFFICE = "/api/v1/admin/attendance-qr/print-design";
  private static final String EVENT =
      "/api/v1/admin/event-occurrences/{occurrenceId}/qr/print-design";
  private final QrPrintService service;

  QrPrintController(QrPrintService service) {
    this.service = service;
  }

  @GetMapping({OFFICE, EVENT})
  QrPrintService.State load(
      @AuthenticationPrincipal Identity actor,
      @PathVariable(value = "occurrenceId", required = false) UUID occurrence) {
    return service.load(actor.employeeId(), occurrence);
  }

  @PutMapping(
      path = {OFFICE, EVENT},
      consumes = MediaType.APPLICATION_JSON_VALUE)
  QrPrintService.State save(
      @AuthenticationPrincipal Identity actor,
      @PathVariable(value = "occurrenceId", required = false) UUID occurrence,
      @RequestBody Write input) {
    return service.save(actor.employeeId(), occurrence, input.design(), input.expectedRevision());
  }

  @ExceptionHandler(QrPrintService.Rejected.class)
  ProblemDetail rejected(QrPrintService.Rejected error) {
    return switch (error.reason) {
      case DENIED ->
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
      case MISSING ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND,
              "event_occurrence_not_found",
              "The event occurrence was not found.");
      case SERIES_HIDDEN ->
          ApiProblems.create(
              HttpStatus.CONFLICT, "event_series_hidden", "Restore the event series first.");
      case OCCURRENCE_HIDDEN ->
          ApiProblems.create(
              HttpStatus.CONFLICT, "event_occurrence_hidden", "Restore the occurrence first.");
      case EVENT_ENDED ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_occurrence_ended",
              "Print settings cannot be changed after the occurrence has ended.");
      case INVALID ->
          ApiProblems.create(
              HttpStatus.BAD_REQUEST,
              "invalid_qr_print_design",
              "Check the paper size, text and QR positioning.");
      case BACKGROUND_MISSING ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND, "qr_background_not_found", "The background was not found.");
      case CONFLICT ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "qr_print_design_changed",
              "Reload the saved print design before editing.");
    };
  }

  record Write(JsonNode design, JsonNode expectedRevision) {}
}
