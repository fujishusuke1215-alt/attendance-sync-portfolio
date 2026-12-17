package jp.example.attendance.demo;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.SQLException;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.zip.CRC32;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * A single Flyway migration for an empty, newly reserved browser workspace. Normal databases still
 * apply and validate the individual SQL files. Existing workspaces are never migrated.
 */
final class FreshDemoMigration implements JavaMigration {
  private static final List<Integer> EXPECTED_VERSIONS =
      IntStream.concat(IntStream.rangeClosed(1, 21), IntStream.rangeClosed(100, 107))
          .boxed()
          .toList();
  static final String VERSION = EXPECTED_VERSIONS.getLast().toString();
  private static final Pattern SCRIPT = Pattern.compile("V([1-9][0-9]*)__\\w+\\.sql");

  private final String schema;
  private final String sql;

  private FreshDemoMigration(String schema, String sql) {
    this.schema = schema;
    this.sql = sql;
  }

  static void install(DataSource source, String schema) {
    if (!schema.matches("demo_[0-9a-f]{32}")) {
      throw new IllegalArgumentException("Invalid workspace schema.");
    }
    Flyway.configure()
        .dataSource(source)
        .schemas(schema)
        .defaultSchema(schema)
        .createSchemas(false)
        .skipDefaultResolvers(true)
        .skipDefaultCallbacks(true)
        .javaMigrations(new FreshDemoMigration(schema, scripts()))
        .load()
        .migrate();
  }

  private static String scripts() {
    var resources = new PathMatchingResourcePatternResolver();
    var scripts = new TreeMap<Integer, String>();
    try {
      for (String directory : List.of("migration", "dev", "public-demo")) {
        for (var file : resources.getResources("classpath*:db/" + directory + "/**/*.sql")) {
          var match = SCRIPT.matcher(file.getFilename());
          if (!match.matches()) throw new IllegalStateException("Unsupported demo migration.");
          int version = Integer.parseInt(match.group(1));
          String script = file.getContentAsString(UTF_8).strip();
          if (!script.endsWith(";") || scripts.putIfAbsent(version, script) != null) {
            throw new IllegalStateException("Invalid or duplicate demo migration V" + version);
          }
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    // Fail closed on missing build resources or a new version that has not been checked for
    // transactional execution. These are the schema, development and public sample versions.
    if (!List.copyOf(scripts.keySet()).equals(EXPECTED_VERSIONS)) {
      throw new IllegalStateException("Missing or unreviewed demo migration.");
    }
    return String.join("\n", scripts.values());
  }

  @Override
  public void migrate(Context context) throws SQLException {
    var connection = context.getConnection();
    try (var check =
        connection.prepareStatement(
            """
            SELECT 1 FROM public.demo_workspace_sessions
            WHERE schema_name = ? AND schema_name = current_schema() AND status = 'initializing'
              AND NOT EXISTS (
                SELECT 1 FROM pg_catalog.pg_tables
                WHERE schemaname = current_schema() AND tablename <> 'flyway_schema_history'
              )
            FOR UPDATE
            """)) {
      check.setString(1, schema);
      try (var rows = check.executeQuery()) {
        if (!rows.next()) throw new SQLException("Expected an empty reserved browser workspace.");
      }
    }
    // The driver handles PostgreSQL dollar quoting, functions and DO blocks. No browser input
    // is part of this statement. Flyway owns this connection and its transaction.
    try (var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  @Override
  public MigrationVersion getVersion() {
    return MigrationVersion.fromVersion(VERSION);
  }

  @Override
  public String getDescription() {
    return "Initialize a fresh browser workspace";
  }

  @Override
  public Integer getChecksum() {
    var crc = new CRC32();
    // Preserve function bodies exactly as packaged, while keeping the checksum independent
    // of Git's line-ending convention on the build host.
    crc.update(sql.replace("\r\n", "\n").getBytes(UTF_8));
    return (int) crc.getValue();
  }

  @Override
  public boolean canExecuteInTransaction() {
    return true;
  }
}
