package jp.example.attendance.accesslog;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import jp.example.attendance.identity.IdentityProvider.Identity;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Supplies a fictional CSV for the seeded comparison day in this workspace only. */
@RestController
@Profile("public-demo")
class PublicDemoAccessCsvController {
  private final AccessLogService access;
  private final JdbcClient jdbc;

  PublicDemoAccessCsvController(AccessLogService access, JdbcClient jdbc) {
    this.access = access;
    this.jdbc = jdbc;
  }

  @GetMapping("/api/v1/admin/demo/access-log-csv")
  ResponseEntity<byte[]> download(@AuthenticationPrincipal Identity identity) {
    access.requireImportPermission(identity.employeeId());
    LocalDate day =
        jdbc.sql(
                """
                SELECT entry_date FROM access_log_entries
                WHERE import_id = '50000000-0000-4000-8000-000000000001'
                  AND employee_id IN (
                    '00000000-0000-4000-8000-000000000015',
                    '00000000-0000-4000-8000-000000000016',
                    '00000000-0000-4000-8000-000000000018'
                  )
                ORDER BY entry_date DESC LIMIT 1
                """)
            .query(LocalDate.class)
            .optional()
            .orElse(null);
    if (day == null) return ResponseEntity.notFound().build();
    LocalDate start =
        day.withDayOfMonth(day.getDayOfMonth() <= 10 ? 1 : day.getDayOfMonth() <= 20 ? 11 : 21);
    LocalDate end =
        start.getDayOfMonth() == 1
            ? start.plusDays(9)
            : start.getDayOfMonth() == 11
                ? start.plusDays(9)
                : start.withDayOfMonth(start.lengthOfMonth());
    var format = DateTimeFormatter.ofPattern("uuuu/MM/dd");
    String date = day.format(format);
    String csv =
        "\uFEFF通行日時："
            + start.format(format)
            + " 0:00～"
            + end.format(format)
            + " 23:59\r\n"
            + "通行日時,通行内容,個人番号\r\n"
            + date
            + " 09:00,入室,DEMO-CARD-D-1\r\n"
            + date
            + " 09:02,入室,DEMO-CARD-QUALITY-1\r\n"
            + date
            + " 09:05,入室,DEMO-CARD-QUALITY-2\r\n"
            + date
            + " 09:03,入室,DEMO-CARD-QUALITY-3\r\n"
            + date
            + " 09:10,入室,DEMO-CARD-QUALITY-4\r\n"
            + date
            + " 09:10,入室,DEMO-CARD-C-1\r\n"
            + date
            + " 09:10,退室,DEMO-CARD-D-1\r\n";
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=fictional-access.csv")
        .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
        .body(csv.getBytes(StandardCharsets.UTF_8));
  }
}
