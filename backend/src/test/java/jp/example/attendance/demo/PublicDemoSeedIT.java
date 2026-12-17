package jp.example.attendance.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.UUID;
import jp.example.attendance.DisposablePostgres;
import jp.example.attendance.accesslog.PublicDemoAccessScenario;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Exercises the browser seed with a fixed JST clock on disposable PostgreSQL. */
class PublicDemoSeedIT {
  @Test
  void identifiesAnOlderWorkspaceWithoutReapplyingItsSeed() throws Exception {
    String schema = "seed_revision_" + UUID.randomUUID().toString().replace("-", "");
    String url = DisposablePostgres.databaseUrl();
    String password = DisposablePostgres.databasePassword();
    try {
      var migrations =
          Flyway.configure()
              .dataSource(url, "attendance_it", password)
              .schemas(schema)
              .defaultSchema(schema)
              .locations("classpath:db/migration", "classpath:db/dev", "classpath:db/public-demo");
      migrations.target("105").load().migrate();
      try (var connection = DriverManager.getConnection(url, "attendance_it", password)) {
        connection.setSchema(schema);
        var jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
        var controller = new DemoSessionController(null, jdbc);
        var workspace =
            new DemoWorkspaceSession(UUID.randomUUID(), schema, "", "admin", "", false, 0);
        assertThat(controller.current(workspace).currentSampleData()).isFalse();
        assertThat(controller.current(workspace).resumeAvailable()).isTrue();

        migrations.target("106").load().migrate();
        assertThat(controller.current(workspace).currentSampleData()).isFalse();
        assertThat(
                jdbc.sql("SELECT revision FROM public_demo_sample_revision")
                    .query(Integer.class)
                    .single())
            .isEqualTo(2);

        migrations.target("107").load().migrate();
        assertThat(
                jdbc.sql("SELECT revision FROM public_demo_sample_revision")
                    .query(Integer.class)
                    .single())
            .isEqualTo(3);
        assertThat(controller.current(workspace).currentSampleData()).isTrue();
      }
    } finally {
      try (var connection = DriverManager.getConnection(url, "attendance_it", password);
          var statement = connection.createStatement()) {
        statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
      }
    }
  }

  @Test
  void seedsCurrentAndPreviousMonthsAtJstBoundaries() throws Exception {
    var nonces = new HashSet<UUID>();
    for (String instant :
        new String[] {
          "2025-12-31T15:00:01Z",
          "2026-01-31T15:05:00Z",
          "2026-02-28T15:00:01Z",
          "2026-12-15T05:00:00Z",
          "2026-12-21T14:59:59Z"
        }) {
      String schema = "seed_probe_" + UUID.randomUUID().toString().replace("-", "");
      String url = DisposablePostgres.databaseUrl();
      String password = DisposablePostgres.databasePassword();
      try {
        Flyway.configure()
            .dataSource(url, "attendance_it", password)
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration", "classpath:db/dev", "classpath:db/public-demo")
            .target("103")
            .load()
            .migrate();
        try (var connection = DriverManager.getConnection(url, "attendance_it", password)) {
          connection.setSchema(schema);
          connection.setAutoCommit(false);
          try (var input =
              getClass()
                  .getResourceAsStream(
                      "/db/public-demo/V104__seed_browser_demo_comparison_data.sql")) {
            assertThat(input).isNotNull();
            String sql =
                new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("transaction_timestamp()", "TIMESTAMPTZ '" + instant + "'")
                    .replace("clock_timestamp()", "TIMESTAMPTZ '" + instant + "'");
            ScriptUtils.executeSqlScript(
                connection, new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)));
          }
          ScriptUtils.executeSqlScript(
              connection,
              new ClassPathResource("db/public-demo/V106__identify_browser_sample_revision.sql"));
          ScriptUtils.executeSqlScript(
              connection,
              new ClassPathResource(
                  "db/public-demo/V107__separate_access_comparison_from_history.sql"));
          connection.commit();
          LocalDate today = Instant.parse(instant).atZone(ZoneId.of("Asia/Tokyo")).toLocalDate();
          for (int id : new int[] {5, 6, 11}) {
            String employee = "00000000-0000-4000-8000-" + String.format("%012d", id);
            assertThat(
                    count(
                        connection,
                        "SELECT count(*) FROM attendance_check_ins WHERE employee_id = ?::uuid "
                            + "AND attendance_date >= ?::date",
                        employee,
                        today.withDayOfMonth(1).toString()))
                .isGreaterThanOrEqualTo(1);
            assertThat(
                    count(
                        connection,
                        "SELECT count(*) FROM attendance_check_ins WHERE employee_id = ?::uuid "
                            + "AND attendance_date >= ?::date AND attendance_date < date_trunc('month', "
                            + "CAST('"
                            + today
                            + "' AS date))::date",
                        employee,
                        today.minusMonths(1).withDayOfMonth(1).toString()))
                .isEqualTo(2);
          }
          assertThat(
                  count(
                      connection,
                      "SELECT count(*) FROM attendance_check_ins WHERE checked_at > ?::timestamptz",
                      instant))
              .isZero();
          // A month boundary can put the comparison day inside the previous-month history.
          assertThat(
                  count(
                      connection,
                      """
            SELECT count(DISTINCT CASE
              WHEN c.checked_at IS NULL THEN 'entry only'
              WHEN a.first_entry_at IS NULL THEN 'office only'
              WHEN a.first_entry_at - c.checked_at >= interval '1 minute' THEN 'early'
              ELSE 'match' END)
            FROM attendance_check_ins c FULL JOIN access_log_entries a
                ON c.employee_id = a.employee_id AND c.attendance_date = a.entry_date
            WHERE COALESCE(c.employee_id,a.employee_id) IN
              (SELECT employee_id FROM employee_department_memberships WHERE department_id='quality' AND active)
              AND COALESCE(c.attendance_date,a.entry_date) = (SELECT max(entry_date) FROM access_log_entries
                        WHERE employee_id='00000000-0000-4000-8000-000000000015')
              AND COALESCE(c.attendance_date,a.entry_date) < ?::date
            """,
                      today.toString()))
              .as("quality comparison on %s", today)
              .isEqualTo(4);
          PublicDemoAccessScenario.verify(connection, false);
          try (var statement = connection.createStatement();
              var rows =
                  statement.executeQuery(
                      "SELECT nonce FROM event_qrs WHERE occurrence_id = "
                          + "'40000000-0000-4000-8000-000000000002'")) {
            assertThat(rows.next()).isTrue();
            assertThat(nonces.add(rows.getObject(1, UUID.class))).isTrue();
          }
          assertThat(
                  count(
                      connection,
                      "SELECT count(*) FROM attendance_check_ins c LEFT JOIN zac_attendance_sync_state s "
                          + "ON s.employee_id = c.employee_id AND s.attendance_date = c.attendance_date "
                          + "WHERE s.state IS DISTINCT FROM 'succeeded' AND ?::text IS NOT NULL",
                      instant))
              .isZero();
        }
      } finally {
        // Only the random schema created in this disposable test database is removed.
        try (var connection = DriverManager.getConnection(url, "attendance_it", password);
            var statement = connection.createStatement()) {
          statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
      }
    }
  }

  private static long count(Connection connection, String sql, String... parameters)
      throws Exception {
    try (var statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < parameters.length; i++) statement.setString(i + 1, parameters[i]);
      try (var rows = statement.executeQuery()) {
        assertThat(rows.next()).isTrue();
        return rows.getLong(1);
      }
    }
  }
}
