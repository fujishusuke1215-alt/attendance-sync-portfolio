package jp.example.attendance.checkinqr;

import java.util.List;
import jp.example.attendance.checkinqr.CheckInQrRepository.AuditEntry;
import jp.example.attendance.checkinqr.CheckInQrService.Change;
import jp.example.attendance.checkinqr.CheckInQrService.State;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/admin/attendance-qr")
class CheckInQrController {
  private final CheckInQrService service;

  CheckInQrController(CheckInQrService service) {
    this.service = service;
  }

  @GetMapping
  State current(@AuthenticationPrincipal Identity identity) {
    return service.status(identity.employeeId()).orElseThrow(CheckInQrController::denied);
  }

  @PostMapping
  ResponseEntity<State> issue(@AuthenticationPrincipal Identity identity) {
    return respond(service.issue(identity.employeeId()), HttpStatus.CREATED);
  }

  @PostMapping(path = "/rotate", consumes = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<State> rotate(
      @AuthenticationPrincipal Identity identity, @RequestBody Rotation request) {
    var revision = request.expectedRevision();
    return respond(
        service.rotate(
            identity.employeeId(),
            revision != null && revision.isString() ? revision.stringValue() : null),
        HttpStatus.OK);
  }

  @GetMapping("/audit")
  Audit audit(@AuthenticationPrincipal Identity identity) {
    return new Audit(
        service.recentAudit(identity.employeeId()).orElseThrow(CheckInQrController::denied));
  }

  private static ResponseEntity<State> respond(Change change, HttpStatus success) {
    return switch (change.outcome()) {
      case CHANGED -> ResponseEntity.status(success).body(change.state());
      case DENIED -> throw denied();
      case CONFLICT ->
          throw problem(
              HttpStatus.CONFLICT, "qr_state_changed", "Reload the current QR before changing it.");
      case INVALID ->
          throw problem(
              HttpStatus.BAD_REQUEST, "invalid_request", "Provide a valid expected QR revision.");
    };
  }

  private static ErrorResponseException denied() {
    return problem(HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
  }

  private static ErrorResponseException problem(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, ApiProblems.create(status, code, detail), null);
  }

  record Rotation(JsonNode expectedRevision) {}

  record Audit(List<AuditEntry> entries) {}
}
