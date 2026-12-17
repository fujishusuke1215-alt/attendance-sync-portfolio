package jp.example.attendance.accesslog;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import jp.example.attendance.DisposablePostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

class AccessLogImportLockIT {
  private static final UUID ACTOR = UUID.fromString("00000000-0000-4000-8000-000000000005");

  @Test
  void resolvesTheSameCardsAgainstLegacyAndCurrentWorkspaceEmployees() throws Exception {
    String schema = "access_roster_" + UUID.randomUUID().toString().replace("-", "");
    try {
      verifyWorkspaceImport(schema, true, 1, 3);
      verifyWorkspaceImport(schema, false, 4, 1);
    } finally {
      try (var connection = connection();
          var statement = connection.createStatement()) {
        statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
      }
    }
  }

  private static void verifyWorkspaceImport(
      String schema, boolean legacy, int expectedEntries, int expectedUnresolved) throws Exception {
    var migrations =
        Flyway.configure()
            .dataSource(
                DisposablePostgres.databaseUrl(),
                "attendance_it",
                DisposablePostgres.databasePassword())
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration", "classpath:db/dev", "classpath:db/public-demo");
    if (legacy) migrations.target("103");
    migrations.load().migrate();
    try (var connection = connection()) {
      connection.setSchema(schema);
      connection.setAutoCommit(false);
      try {
        var template = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        var client = JdbcClient.create(template);
        var repository = new AccessLogRepository(client, template);
        var parser = new AccessLogCsvParser(new DemoAccessCardResolver());
        PublicDemoAccessScenario.verify(connection, legacy);
        // A former employee's historical card must still resolve.
        template.update(
            "UPDATE employees SET active = false WHERE id = '00000000-0000-4000-8000-000000000001'");
        String csv =
            """
            通行日時：2099/06/11 00:00 ～ 2099/06/20 23:59
            通行日時,通行内容,個人番号
            2099/06/18 09:00,入室,DEMO-CARD-A-1
            2099/06/18 08:00,入室,DEMO-CARD-A-2
            2099/06/18 09:05,入室,DEMO-CARD-QUALITY-1
            2099/06/19 09:06,入室,DEMO-CARD-QUALITY-1
            2099/06/19 09:07,入室,DEMO-CARD-QUALITY-2
            2099/06/19 09:08,入室,UNKNOWN-DEMO-CARD
            """;
        var parsed =
            parser.parse(csv.getBytes(StandardCharsets.UTF_8), repository.existingCardOwners());
        var result = repository.replacePeriod(ACTOR, parsed);
        assertThat(result.importedEntryCount()).isEqualTo(expectedEntries);
        assertThat(result.unresolvedCardCount()).isEqualTo(expectedUnresolved);
        assertThat(
                template.queryForObject(
                    "SELECT count(*) FROM access_log_entries WHERE import_id = ?",
                    Integer.class,
                    result.id()))
            .isEqualTo(expectedEntries);
      } finally {
        connection.rollback();
      }
    }
  }

  @Test
  void replacingTheSamePeriodInAnotherWorkspaceDoesNotWaitForTheFirstCommit() throws Exception {
    try (var first = connection();
        var second = connection()) {
      var firstWorkspace = workspace(first);
      var secondWorkspace = workspace(second);
      var period =
          new AccessLogCsvParser.Parsed(
              LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10), 0, 0, 0, List.of());

      // Keep the first transaction and its advisory lock open throughout the second import.
      var original = firstWorkspace.replacePeriod(ACTOR, period);
      try (var statement = first.createStatement();
          var locks =
              statement.executeQuery(
                  "SELECT 1 FROM pg_locks WHERE pid = pg_backend_pid() "
                      + "AND locktype = 'advisory' AND granted")) {
        assertThat(locks.next()).isTrue();
      }
      var other = secondWorkspace.replacePeriod(ACTOR, period);
      assertThat(other.id()).isNotEqualTo(original.id());
      assertThat(original.status()).isEqualTo("active");
      assertThat(other.status()).isEqualTo("active");
    }
  }

  private static Connection connection() throws Exception {
    return DriverManager.getConnection(
        DisposablePostgres.databaseUrl(), "attendance_it", DisposablePostgres.databasePassword());
  }

  private static AccessLogRepository workspace(Connection connection) throws Exception {
    // The schemas and their sample rows are rolled back when these direct connections close.
    connection.setAutoCommit(false);
    String schema = "access_probe_" + UUID.randomUUID().toString().replace("-", "");
    try (var statement = connection.createStatement()) {
      statement.execute("CREATE SCHEMA " + schema);
      statement.execute("SET LOCAL search_path TO " + schema);
      statement.execute("SET LOCAL lock_timeout = '2s'");
      statement.execute("CREATE TABLE employees (id uuid PRIMARY KEY, display_name text)");
    }
    ScriptUtils.executeSqlScript(
        connection,
        new ClassPathResource("db/migration/V17__create_access_log_reconciliation.sql"));
    var template = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    template.update("INSERT INTO employees (id, display_name) VALUES (?, '管理者')", ACTOR);
    return new AccessLogRepository(JdbcClient.create(template), template);
  }
}
