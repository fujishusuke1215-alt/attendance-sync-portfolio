package jp.example.attendance.demo;

import jp.example.attendance.checkinqr.PublicDemoQrStarter;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("public-demo")
class DemoExperienceController {
  private final PublicDemoQrStarter qrStarter;

  DemoExperienceController(PublicDemoQrStarter qrStarter) {
    this.qrStarter = qrStarter;
  }

  @PostMapping("/demo/experience/office-check-in")
  OfficeCheckInStart startOfficeCheckIn() {
    return new OfficeCheckInStart(qrStarter.currentOrIssueForExperience());
  }

  record OfficeCheckInStart(String qrToken) {}
}
