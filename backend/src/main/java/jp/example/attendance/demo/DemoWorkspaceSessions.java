package jp.example.attendance.demo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Creates one schema-backed fictional dataset for each first-party browser cookie. */
@Service
@Profile("public-demo")
class DemoWorkspaceSessions {
  static final String COOKIE_NAME = "attendance_demo";
  static final int COOKIE_MAX_AGE_SECONDS = 86_400;
  private static final int MAX_ACTIVE_WORKSPACES = 32;
  private static final long RETENTION_HOURS = 24;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private final JdbcTemplate jdbc;
  private final DataSource physicalDataSource;

  DemoWorkspaceSessions(
      JdbcTemplate jdbc, @Qualifier("physicalDataSource") DataSource physicalDataSource) {
    this.jdbc = jdbc;
    this.physicalDataSource = physicalDataSource;
  }

  synchronized DemoWorkspaceSession open(String cookieValue) {
    Optional<DemoWorkspaceSession> existing = find(cookieValue);
    if (existing.isPresent()) {
      touch(existing.orElseThrow());
      return existing.orElseThrow();
    }
    cleanupExpired();
    int active =
        jdbc.queryForObject(
            "SELECT count(*) FROM public.demo_workspace_sessions "
                + "WHERE status = 'ready' AND last_seen_at >= clock_timestamp() - (? * interval '1 hour')",
            Integer.class,
            RETENTION_HOURS);
    if (active >= MAX_ACTIVE_WORKSPACES) throw new DemoWorkspaceCapacityException();

    UUID id = UUID.randomUUID();
    String cookie = randomToken(32);
    String cookieHash = hash(cookie);
    String schema = "demo_" + id.toString().replace("-", "");
    jdbc.update(
        "INSERT INTO public.demo_workspace_sessions "
            + "(workspace_id, cookie_hash, schema_name, status) VALUES (?, ?, ?, 'initializing')",
        id,
        cookieHash,
        schema);
    try {
      Flyway.configure()
          .dataSource(physicalDataSource)
          .schemas(schema)
          .defaultSchema(schema)
          .createSchemas(true)
          .locations("classpath:db/migration", "classpath:db/dev", "classpath:db/public-demo")
          .load()
          .migrate();
      jdbc.update(
          "UPDATE public.demo_workspace_sessions SET status = 'ready', last_seen_at = clock_timestamp() "
              + "WHERE workspace_id = ?",
          id);
    } catch (RuntimeException exception) {
      dropSchema(schema);
      jdbc.update("DELETE FROM public.demo_workspace_sessions WHERE workspace_id = ?", id);
      throw exception;
    }
    return new DemoWorkspaceSession(id, schema, cookieHash, null, cookie);
  }

  Optional<DemoWorkspaceSession> find(String cookieValue) {
    if (cookieValue == null || !cookieValue.matches("[A-Za-z0-9_-]{43}")) return Optional.empty();
    List<DemoWorkspaceSession> rows =
        jdbc.query(
            "SELECT workspace_id, schema_name, cookie_hash, selected_employee "
                + "FROM public.demo_workspace_sessions WHERE cookie_hash = ? AND status = 'ready' "
                + "AND last_seen_at >= clock_timestamp() - (? * interval '1 hour')",
            (row, index) ->
                new DemoWorkspaceSession(
                    row.getObject("workspace_id", UUID.class),
                    row.getString("schema_name"),
                    row.getString("cookie_hash"),
                    row.getString("selected_employee"),
                    cookieValue),
            hash(cookieValue),
            RETENTION_HOURS);
    return rows.stream().findFirst();
  }

  void selectEmployee(DemoWorkspaceSession session, String employee) {
    jdbc.update(
        "UPDATE public.demo_workspace_sessions SET selected_employee = ?, last_seen_at = clock_timestamp() "
            + "WHERE workspace_id = ? AND status = 'ready'",
        employee,
        session.id());
  }

  void touch(DemoWorkspaceSession session) {
    jdbc.update(
        "UPDATE public.demo_workspace_sessions SET last_seen_at = clock_timestamp() "
            + "WHERE workspace_id = ? AND status = 'ready'",
        session.id());
  }

  private void cleanupExpired() {
    List<String> expired =
        jdbc.queryForList(
            "SELECT schema_name FROM public.demo_workspace_sessions "
                + "WHERE status <> 'ready' AND last_seen_at < clock_timestamp() - interval '10 minutes' "
                + "OR status = 'ready' AND last_seen_at < clock_timestamp() - (? * interval '1 hour') "
                + "ORDER BY last_seen_at LIMIT 16",
            String.class,
            RETENTION_HOURS);
    for (String schema : expired) {
      if (!schema.matches("demo_[0-9a-f]{32}")) continue;
      dropSchema(schema);
      jdbc.update("DELETE FROM public.demo_workspace_sessions WHERE schema_name = ?", schema);
    }
  }

  private void dropSchema(String schema) {
    if (!schema.matches("demo_[0-9a-f]{32}")) throw new IllegalArgumentException("Invalid schema.");
    jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
  }

  private static String randomToken(int bytes) {
    byte[] value = new byte[bytes];
    RANDOM.nextBytes(value);
    return ENCODER.encodeToString(value);
  }

  private static String hash(String value) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
      return java.util.HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable.", exception);
    }
  }

  static final class DemoWorkspaceCapacityException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    DemoWorkspaceCapacityException() {
      super("Demo capacity is temporarily full.");
    }
  }
}
