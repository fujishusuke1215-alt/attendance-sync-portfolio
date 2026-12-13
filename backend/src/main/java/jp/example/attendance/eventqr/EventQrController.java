package jp.example.attendance.eventqr;

import java.util.List;
import java.util.UUID;
import jp.example.attendance.eventqr.EventQrRepository.AuditEntry;
import jp.example.attendance.eventqr.EventQrService.Change;
import jp.example.attendance.eventqr.EventQrService.Outcome;
import jp.example.attendance.eventqr.EventQrService.State;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/admin/event-occurrences/{occurrenceId}/qr")
class EventQrController {
  private final EventQrService service;

  EventQrController(EventQrService service) {
    this.service = service;
  }

  @GetMapping
  State status(@AuthenticationPrincipal Identity actor, @PathVariable("occurrenceId") UUID id) {
    Change result = service.status(id, actor.employeeId());
    requireSuccess(result.outcome());
    return result.state();
  }

  @PostMapping
  ResponseEntity<State> issue(
      @AuthenticationPrincipal Identity actor, @PathVariable("occurrenceId") UUID id) {
    Change result = service.issue(id, actor.employeeId());
    requireSuccess(result.outcome());
    return ResponseEntity.status(HttpStatus.CREATED).body(result.state());
  }

  @PostMapping(path = "/rotate", consumes = MediaType.APPLICATION_JSON_VALUE)
  State rotate(
      @AuthenticationPrincipal Identity actor,
      @PathVariable("occurrenceId") UUID id,
      @RequestBody Rotation body) {
    var revision = body.expectedRevision();
    Change result =
        service.rotate(
            id,
            actor.employeeId(),
            revision != null && revision.isString() ? revision.stringValue() : null);
    requireSuccess(result.outcome());
    return result.state();
  }

  @GetMapping("/audit")
  Audit audit(@AuthenticationPrincipal Identity actor, @PathVariable("occurrenceId") UUID id) {
    var result = service.audit(id, actor.employeeId());
    requireSuccess(result.outcome());
    return new Audit(result.entries());
  }

  private static void requireSuccess(Outcome outcome) {
    switch (outcome) {
      case OK -> {}
      case DENIED ->
          throw problem(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
      case MISSING ->
          throw problem(
              HttpStatus.NOT_FOUND,
              "event_occurrence_not_found",
              "The event occurrence was not found.");
      case INVALID ->
          throw problem(
              HttpStatus.BAD_REQUEST, "invalid_request", "Provide a valid expected QR revision.");
      case CONFLICT ->
          throw problem(
              HttpStatus.CONFLICT, "qr_state_changed", "Reload the current QR before changing it.");
      case ENDED ->
          throw problem(
              HttpStatus.CONFLICT,
              "event_qr_ended",
              "An ended occurrence cannot issue or rotate a QR.");
      case HIDDEN ->
          throw problem(
              HttpStatus.CONFLICT,
              "event_occurrence_hidden",
              "Restore this occurrence before issuing a QR.");
      case SERIES_HIDDEN ->
          throw problem(
              HttpStatus.CONFLICT,
              "event_series_hidden",
              "Restore this event series before issuing a QR.");
    }
  }

  private static ErrorResponseException problem(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, ApiProblems.create(status, code, detail), null);
  }

  record Rotation(JsonNode expectedRevision) {}

  record Audit(List<AuditEntry> entries) {}
}
