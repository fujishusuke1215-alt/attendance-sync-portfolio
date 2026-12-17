package jp.example.attendance.demo;

import jp.example.attendance.identity.IdentityProvider.Identity;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Explicit browser action for adding a fictional previous-day row to the demo workspace. */
@RestController
@Profile("public-demo")
@RequestMapping("/api/v1/admin/demo/past-check-in")
class DemoDataController {
  private final DemoPendingCheckInSeeder seeder;

  DemoDataController(DemoPendingCheckInSeeder seeder) {
    this.seeder = seeder;
  }

  @PostMapping
  DemoPendingCheckInSeeder.Result seed(@AuthenticationPrincipal Identity identity) {
    return seeder.seed(identity.employeeId());
  }
}
