package jp.example.attendance.web;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {
  private final JdbcClient jdbc;

  HealthController(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @GetMapping("/health")
  Health health() {
    return new Health("ok", "development");
  }

  @GetMapping("/health/ready")
  Health ready() {
    jdbc.sql("SELECT 1 FROM attendance_check_ins LIMIT 1").query(Integer.class).optional();
    return new Health("ready", "development");
  }

  record Health(String status, String mode) {}
}
