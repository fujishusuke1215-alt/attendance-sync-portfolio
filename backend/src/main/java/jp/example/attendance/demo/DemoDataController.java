package jp.example.attendance.demo;

import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Explicit browser action for adding a fictional previous-day row to the demo workspace. */
@RestController
@Profile("public-demo")
@RequestMapping("/api/v1/admin/demo/past-check-in")
class DemoDataController {
  private final AdministratorAccess administrators;
  private final DemoPendingCheckInSeeder seeder;

  DemoDataController(AdministratorAccess administrators, DemoPendingCheckInSeeder seeder) {
    this.administrators = administrators;
    this.seeder = seeder;
  }

  @PostMapping
  DemoPendingCheckInSeeder.Result seed(@AuthenticationPrincipal Identity identity) {
    if (!administrators.allows(identity.employeeId())) {
      throw new ErrorResponseException(
          HttpStatus.FORBIDDEN,
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required."),
          null);
    }
    return seeder.seed();
  }
}
