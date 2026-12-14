package jp.example.attendance.organization;

import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("dev | public-demo")
@RequestMapping("/api/v1/admin/organization-sync")
class OrganizationSyncController {
  private final OrganizationSyncService service;

  OrganizationSyncController(OrganizationSyncService service) {
    this.service = service;
  }

  @PostMapping
  OrganizationSyncResult synchronize(@AuthenticationPrincipal Identity identity) {
    OrganizationSyncResult result;
    try {
      result = service.synchronize(identity.employeeId());
    } catch (OrganizationSnapshotValidator.InvalidSnapshot ignored) {
      throw problem(
          HttpStatus.CONFLICT,
          "organization_snapshot_rejected",
          "The complete organization snapshot was rejected without changing stored data.");
    }
    return switch (result.outcome()) {
      case "completed" -> result;
      case "denied" ->
          throw problem(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
      case "last_administrator" ->
          throw problem(
              HttpStatus.CONFLICT,
              "last_administrator",
              "The snapshot would deactivate every active administrator.");
      default -> throw new IllegalStateException("Unexpected organization sync outcome.");
    };
  }

  private static ErrorResponseException problem(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, ApiProblems.create(status, code, detail), null);
  }
}
