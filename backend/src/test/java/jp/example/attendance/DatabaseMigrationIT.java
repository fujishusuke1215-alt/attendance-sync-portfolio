package jp.example.attendance;

import static jp.example.attendance.DisposablePostgres.databasePassword;
import static jp.example.attendance.DisposablePostgres.databaseUrl;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import jp.example.attendance.organization.OrganizationSyncService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

class DatabaseMigrationIT extends PostgresApiTestSupport {
  @Test
  void migratesPostgresAndReportsLivenessAndReadiness() throws Exception {
    assertThat(jdbc.sql("SELECT version()").query(String.class).single())
        .startsWith("PostgreSQL 17.");
    assertThat(
            jdbc.sql(
                    """
                    SELECT version FROM flyway_schema_history WHERE type = 'SQL' AND success ORDER BY installed_rank
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16",
            "17", "18", "19", "20", "21", "100", "101", "102");

    var health = send("/health", null, null);
    assertThat(health.statusCode()).isEqualTo(200);
    assertThat(body(health).path("status").stringValue()).isEqualTo("ok");
    assertThat(body(health).path("mode").stringValue()).isEqualTo("development");

    var ready = send("/health/ready", null, null);
    assertThat(ready.statusCode()).isEqualTo(200);
    assertThat(body(ready).path("status").stringValue()).isEqualTo("ready");
  }

  @Test
  void retainsAnExistingPunchWhenUpgradingFromVersionOne() throws Exception {
    var upgrade =
        Flyway.configure()
            .dataSource(databaseUrl(), "attendance_it", databasePassword())
            .defaultSchema("upgrade_probe")
            .locations("classpath:db/migration", "classpath:db/dev");
    upgrade.target("1").load().migrate();
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO upgrade_probe.attendance_check_ins (employee_id, attendance_date, checked_at)
          VALUES ('00000000-0000-4000-8000-000000000001', DATE '2026-01-01', TIMESTAMPTZ '2026-01-01 01:00:00+00')
          """);
    }

    upgrade.target("9").load().migrate();
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO upgrade_probe.event_series (id, name, created_by)
          VALUES ('00000000-0000-4000-8000-000000009000', '既存の勉強会', '00000000-0000-4000-8000-000000000005');
          INSERT INTO upgrade_probe.event_occurrences (id, series_id, name, start_date, end_date, created_by)
          VALUES
            ('00000000-0000-4000-8000-000000009002', '00000000-0000-4000-8000-000000009000', '同日の後', '2026-12-02', '2026-12-02', '00000000-0000-4000-8000-000000000005'),
            ('00000000-0000-4000-8000-000000009001', '00000000-0000-4000-8000-000000009000', '同日の前', '2026-12-02', '2026-12-02', '00000000-0000-4000-8000-000000000005'),
            ('00000000-0000-4000-8000-000000009003', '00000000-0000-4000-8000-000000009000', '最初の日', '2026-12-01', '2026-12-01', '00000000-0000-4000-8000-000000000005');
          INSERT INTO upgrade_probe.event_attendances (occurrence_id, employee_id, attendance_date, recorded_at)
          VALUES ('00000000-0000-4000-8000-000000009001', '00000000-0000-4000-8000-000000000001', '2026-12-02', '2026-12-02 09:00:00+09');
          """);
    }
    upgrade.target("10").load().migrate();
    try (var connection = openDirectConnection();
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          UPDATE upgrade_probe.event_occurrences SET hidden_at = now()
          WHERE id = '00000000-0000-4000-8000-000000009001';
          INSERT INTO upgrade_probe.event_qrs (occurrence_id, revision, nonce) VALUES
            ('00000000-0000-4000-8000-000000009001', 3, '00000000-0000-4000-8000-000000001000'),
            ('00000000-0000-4000-8000-000000009002', 1, '00000000-0000-4000-8000-000000001001');
          """);
    }
    upgrade.target("11").load().migrate();
    assertThat(
            jdbc.sql(
                    """
                    SELECT revision || ':' || (nonce IS NOT NULL)
                    FROM upgrade_probe.event_qrs ORDER BY occurrence_id
                    """)
                .query(String.class)
                .list())
        .containsExactly("3:false", "1:true");
    upgrade.target("12").load().migrate();
    assertThat(
            jdbc.sql("SELECT edit_revision FROM upgrade_probe.event_occurrences")
                .query(Long.class)
                .list())
        .containsExactly(0L, 0L, 0L);
    upgrade.target("13").load().migrate();
    jdbc.sql(
            """
            INSERT INTO upgrade_probe.permission_audit (actor_id, action, outcome)
            VALUES ('00000000-0000-4000-8000-000000000001', 'permissions_read', 'denied')
            """)
        .update();
    upgrade.target("14").load().migrate();
    upgrade.target("15").load().migrate();
    assertThat(
            jdbc.sql("SELECT count(*) FROM upgrade_probe.qr_print_designs")
                .query(Long.class)
                .single())
        .isZero();
    jdbc.sql(
            """
            INSERT INTO upgrade_probe.qr_print_designs
              (revision, width_px, height_px, headline, guidance, qr_x, qr_y, qr_percent, updated_by)
            VALUES (1, 1000, 1000, '既存の見出し', '', 30, 30, 40, '00000000-0000-4000-8000-000000000005')
            """)
        .update();
    upgrade.target("17").load().migrate();
    assertThat(
            jdbc.sql(
                    """
                    SELECT headline || ':' || background_zoom FROM upgrade_probe.qr_print_designs WHERE background_id IS NULL
                    """)
                .query(String.class)
                .single())
        .isEqualTo("既存の見出し:100");
    assertThat(
            jdbc.sql("SELECT action FROM upgrade_probe.permission_audit")
                .query(String.class)
                .list())
        .containsExactly("permissions_read");
    assertThat(
            jdbc.sql("SELECT count(*) FROM upgrade_probe.event_organizers")
                .query(Long.class)
                .single())
        .isEqualTo(2);
    assertThat(
            jdbc.sql(
                    """
                    SELECT (s.hidden_at IS NULL) || ':' || (o.hidden_at IS NULL) || ':' ||
                           (q.nonce IS NOT NULL)
                    FROM upgrade_probe.event_series s
                    JOIN upgrade_probe.event_occurrences o ON o.series_id = s.id
                    JOIN upgrade_probe.event_qrs q ON q.occurrence_id = o.id
                    ORDER BY o.id
                    """)
                .query(String.class)
                .list())
        .containsExactly("true:false:false", "true:true:true");
    assertThat(
            jdbc.sql(
                    """
                    SELECT name || ':' || occurrence_number FROM upgrade_probe.event_occurrences
                    ORDER BY occurrence_number
                    """)
                .query(String.class)
                .list())
        .containsExactly("最初の日:1", "同日の前:2", "同日の後:3");
    assertThat(
            jdbc.sql("SELECT last_occurrence_number FROM upgrade_probe.event_series")
                .query(Long.class)
                .single())
        .isEqualTo(3);
    assertThat(
            jdbc.sql("SELECT count(*) FROM upgrade_probe.event_attendances")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    try (var connection = openDirectConnection();
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                """
                SELECT e.display_name, c.checked_at
                FROM upgrade_probe.attendance_check_ins c
                JOIN upgrade_probe.employees e ON e.id = c.employee_id
                WHERE c.attendance_date = DATE '2026-01-01'
                """)) {
      assertThat(rows.next()).isTrue();
      assertThat(rows.getString("display_name")).isEqualTo("社員A");
      assertThat(rows.getObject("checked_at", OffsetDateTime.class).toInstant())
          .isEqualTo(Instant.parse("2026-01-01T01:00:00Z"));
      assertThat(rows.next()).isFalse();
    }
    jdbc.sql(
            """
            INSERT INTO upgrade_probe.access_log_imports
              (id, period_start, period_end, uploaded_by_employee_id, status,
               source_row_count, imported_entry_count, unresolved_card_count, parse_error_count)
            VALUES
              ('00000000-0000-4000-8000-000000009901', DATE '2026-01-01', DATE '2026-01-10',
               '00000000-0000-4000-8000-000000000005', 'active', 1, 1, 0, 0)
            """)
        .update();
    jdbc.sql(
            """
            INSERT INTO upgrade_probe.access_log_entries
              (import_id, employee_id, entry_date, first_entry_at)
            VALUES
              ('00000000-0000-4000-8000-000000009901',
               '00000000-0000-4000-8000-000000000001', DATE '2026-01-05',
               TIMESTAMPTZ '2026-01-05 09:00:00+09')
            """)
        .update();
    assertThat(
            jdbc.sql(
                    "SELECT department_id FROM upgrade_probe.department_view_grants WHERE"
                        + " viewer_id = '00000000-0000-4000-8000-000000000004' ORDER BY"
                        + " department_id")
                .query(String.class)
                .list())
        .containsExactly("operations", "service");

    upgrade.target("101").load().migrate();
    upgrade.target("102").load().migrate();
    assertThat(
            jdbc.sql(
                    "SELECT source_employee_code || ':' || source_position_code FROM"
                        + " upgrade_probe.employees WHERE id ="
                        + " '00000000-0000-4000-8000-000000000004'")
                .query(String.class)
                .single())
        .isEqualTo("DEMO-004:DEPARTMENT_HEAD");
    assertThat(
            jdbc.sql(
                    "SELECT source_department_code FROM upgrade_probe.departments WHERE id ="
                        + " 'service'")
                .query(String.class)
                .single())
        .isEqualTo("FICTIONAL-COMPANY");

    assertThat(
            jdbc.sql(
                    "SELECT id FROM upgrade_probe.employees WHERE source_employee_code ="
                        + " 'DEMO-004'")
                .query(UUID.class)
                .single())
        .isEqualTo(UUID.fromString("00000000-0000-4000-8000-000000000004"));
    assertThat(
            jdbc.sql(
                    "SELECT employee_id FROM upgrade_probe.employee_administrators ORDER BY"
                        + " employee_id")
                .query(UUID.class)
                .list())
        .containsExactly(
            UUID.fromString("00000000-0000-4000-8000-000000000005"),
            UUID.fromString("00000000-0000-4000-8000-000000000006"));
    assertThat(
            jdbc.sql(
                    "SELECT first_entry_at FROM upgrade_probe.access_log_entries WHERE"
                        + " import_id = '00000000-0000-4000-8000-000000009901'")
                .query(OffsetDateTime.class)
                .single()
                .toInstant())
        .isEqualTo(Instant.parse("2026-01-05T00:00:00Z"));

    try (var context =
        new SpringApplicationBuilder(AttendanceApplication.class)
            .profiles("dev")
            .web(WebApplicationType.SERVLET)
            .run(
                "--spring.config.location=classpath:/",
                "--spring.datasource.hikari.jdbc-url="
                    + databaseUrl()
                    + "?currentSchema=upgrade_probe",
                "--spring.datasource.url=" + databaseUrl() + "?currentSchema=upgrade_probe",
                "--spring.datasource.username=attendance_it",
                "--spring.datasource.password=" + databasePassword(),
                "--spring.flyway.enabled=false",
                "--spring.main.banner-mode=off",
                "--server.address=127.0.0.1",
                "--server.port=0",
                "--spring.main.web-application-type=servlet",
                "--ATTENDANCE_DEV_TOKEN_A=" + "A".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_B=" + "B".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_OBSERVER=" + "C".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_MANAGER=" + "M".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_ADMIN=" + "D".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_SCOPED_ADMIN=" + "S".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_UNASSIGNED=" + "U".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_SECTION_MANAGER=" + "N".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_ORGANIZER=" + "E".repeat(43),
                "--ATTENDANCE_DEV_TOKEN_COMBINED=" + "F".repeat(43),
                "--ATTENDANCE_DEV_QR_KEY=" + "A".repeat(43))) {
      var synchronizer = context.getBean(OrganizationSyncService.class);
      UUID administrator = UUID.fromString("00000000-0000-4000-8000-000000000005");
      var first = synchronizer.synchronize(administrator);
      assertThat(first.outcome()).isEqualTo("completed");
      assertThat(first.automaticScopesGranted()).isZero();
      var second = synchronizer.synchronize(administrator);
      assertThat(second.outcome()).isEqualTo("completed");
      assertThat(second.automaticScopesGranted()).isZero();
    }
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM upgrade_probe.employees WHERE source_employee_code IS"
                        + " NOT NULL")
                .query(Long.class)
                .single())
        .isEqualTo(14);
    assertThat(
            jdbc.sql(
                    "SELECT department.display_name FROM upgrade_probe.department_sync_view_grants"
                        + " grant_row JOIN upgrade_probe.departments department ON"
                        + " department.id = grant_row.department_id WHERE grant_row.viewer_id ="
                        + " '00000000-0000-4000-8000-000000000004'")
                .query(String.class)
                .single())
        .isEqualTo("法人営業部");
    assertThat(
            jdbc.sql(
                    "SELECT department_id FROM upgrade_probe.department_view_grants WHERE viewer_id"
                        + " = '00000000-0000-4000-8000-000000000004' ORDER BY department_id")
                .query(String.class)
                .list())
        .isEmpty();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM upgrade_probe.access_log_entries WHERE import_id ="
                        + " '00000000-0000-4000-8000-000000009901'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM upgrade_probe.attendance_check_ins WHERE employee_id ="
                        + " '00000000-0000-4000-8000-000000000001'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM upgrade_probe.event_attendances WHERE employee_id ="
                        + " '00000000-0000-4000-8000-000000000001'")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM upgrade_probe.employee_administrators")
                .query(Long.class)
                .single())
        .isEqualTo(2);
  }
}
