package jp.example.attendance.zacbatch;

import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Browser-accessible manual trigger for the public demo's loopback-only mock. */
@RestController
@Profile("public-demo")
@RequestMapping("/api/v1/admin/demo/attendance-batch")
class PublicDemoBatchController {
  private final AdministratorAccess administrators;
  private final ZacAttendanceBatchService batches;
  private final ZacAttendanceBatchRepository repository;

  PublicDemoBatchController(
      AdministratorAccess administrators,
      ZacAttendanceBatchService batches,
      ZacAttendanceBatchRepository repository) {
    this.administrators = administrators;
    this.batches = batches;
    this.repository = repository;
  }

  @GetMapping
  BatchStatus latest(@AuthenticationPrincipal Identity identity) {
    requireAdministrator(identity);
    return new BatchStatus(repository.latestResult().orElse(null));
  }

  @PostMapping
  ZacAttendanceBatchResult runOnce(@AuthenticationPrincipal Identity identity) {
    requireAdministrator(identity);
    return batches.runOnce();
  }

  private void requireAdministrator(Identity identity) {
    if (!administrators.allows(identity.employeeId())) {
      throw new ErrorResponseException(
          HttpStatus.FORBIDDEN,
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required."),
          null);
    }
  }

  record BatchStatus(ZacAttendanceBatchResult latest) {}
}
