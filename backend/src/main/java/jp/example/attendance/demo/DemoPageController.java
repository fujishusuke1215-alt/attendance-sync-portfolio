package jp.example.attendance.demo;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Serves the React single-page application for QR URLs as well as the root page. */
@Controller
@Profile("public-demo")
class DemoPageController {
  @GetMapping({"/qr-check-in", "/qr-event", "/demo/start"})
  String qrPage() {
    return "forward:/index.html";
  }
}
