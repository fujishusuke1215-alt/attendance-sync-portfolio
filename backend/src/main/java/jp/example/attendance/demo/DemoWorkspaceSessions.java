package jp.example.attendance.demo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates one schema-backed fictional dataset for each first-party browser cookie. */
@Service
@Profile("public-demo")
class DemoWorkspaceSessions {
  private static final Logger LOGGER = LoggerFactory.getLogger(DemoWorkspaceSessions.class);
  static final String COOKIE_NAME = "attendance_demo";
  static final int COOKIE_MAX_AGE_SECONDS = 86_400;
  private static final int MAX_ACTIVE_WORKSPACES = 32;
  private static final long RETENTION_HOURS = 24;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private final JdbcTemplate jdbc;
  private final DataSource physicalDataSource;
  private final TransactionTemplate transaction;

  DemoWorkspaceSessions(
      JdbcTemplate jdbc,
      @Qualifier("physicalDataSource") DataSource physicalDataSource,
      TransactionTemplate transaction) {
    this.transaction = transaction;
    this.jdbc = jdbc;
    this.physicalDataSource = physicalDataSource;
  }

  DemoWorkspaceSession open(String cookieValue) {
    var existing = find(cookieValue);
    if (existing.isPresent()) {
      if (touch(existing.get())) return existing.get();
      // Another tab can change the actor between the two statements.
      var refreshed = find(cookieValue);
      if (refreshed.isPresent()) return refreshed.get();
    }
    return initialize();
  }

  // Flyway needs more than one connection. Queue cold starts outside the four-connection pool.
  // Ordinary API requests and existing sessions never take this monitor.
  private synchronized DemoWorkspaceSession initialize() {
    long started = System.nanoTime();
    // The fixtures use both transaction and wall-clock dates. Discard a never-exposed
    // workspace that crossed midnight in Japan and retry once for the new date.
    for (int attempt = 0; attempt < 2; attempt++) {
      UUID id = UUID.randomUUID();
      String cookie = randomToken(32);
      String cookieHash = hash(cookie);
      String schema = "demo_" + id.toString().replace("-", "");
      transaction.executeWithoutResult(status -> reserve(id, cookieHash, schema));
      try {
        FreshDemoMigration.install(physicalDataSource, schema);
        if (markReady(id)) {
          long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
          LOGGER.info("Initialized fictional browser workspace in {} ms", elapsed);
          return new DemoWorkspaceSession(id, schema, cookieHash, null, cookie, true, elapsed);
        }
      } catch (RuntimeException exception) {
        LOGGER.error(
            "Fictional browser workspace initialization failed ({})",
            exception.getClass().getSimpleName());
        transaction.executeWithoutResult(status -> rollbackInitialization(id, schema));
        throw exception;
      }
      transaction.executeWithoutResult(status -> rollbackInitialization(id, schema));
    }
    throw new IllegalStateException("Unable to initialize samples for one JST day.");
  }

  private boolean markReady(UUID id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
            UPDATE public.demo_workspace_sessions
            SET status = CASE WHEN (created_at AT TIME ZONE 'Asia/Tokyo')::date
                                   = (clock_timestamp() AT TIME ZONE 'Asia/Tokyo')::date
                              THEN 'ready' ELSE 'initializing' END,
                last_seen_at = clock_timestamp()
            WHERE workspace_id = ? AND status = 'initializing'
            RETURNING status = 'ready'
            """,
            Boolean.class,
            id));
  }

  private void reserve(UUID id, String cookieHash, String schema) {
    // Serialize only reservations across processes, not reads or the migrations themselves.
    jdbc.execute(
        "SELECT pg_advisory_xact_lock('public.demo_workspace_sessions'::regclass::int, 182846)");
    cleanupExpired();
    int active =
        jdbc.queryForObject(
            "SELECT count(*) FROM public.demo_workspace_sessions "
                + "WHERE status IN ('initializing', 'ready') "
                + "AND last_seen_at >= clock_timestamp() - (? * interval '1 hour')",
            Integer.class,
            RETENTION_HOURS);
    if (active >= MAX_ACTIVE_WORKSPACES) throw new DemoWorkspaceCapacityException();
    // Claim only a new schema. A name collision rolls the reservation back without touching it.
    jdbc.execute("CREATE SCHEMA " + schema);
    jdbc.update(
        "INSERT INTO public.demo_workspace_sessions "
            + "(workspace_id, cookie_hash, schema_name, status) VALUES (?, ?, ?, 'initializing')",
        id,
        cookieHash,
        schema);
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
                    cookieValue,
                    false,
                    0),
            hash(cookieValue),
            RETENTION_HOURS);
    return rows.stream().findFirst();
  }

  boolean selectEmployee(DemoWorkspaceSession session, String employee) {
    return jdbc.update(
            "UPDATE public.demo_workspace_sessions SET selected_employee = ?, last_seen_at = clock_timestamp() "
                + "WHERE workspace_id = ? AND status = 'ready' "
                + "AND last_seen_at >= clock_timestamp() - (? * interval '1 hour')",
            employee,
            session.id(),
            RETENTION_HOURS)
        == 1;
  }

  boolean touch(DemoWorkspaceSession session) {
    return jdbc.update(
            "UPDATE public.demo_workspace_sessions SET last_seen_at = clock_timestamp() "
                + "WHERE workspace_id = ? AND status = 'ready' AND selected_employee IS NOT DISTINCT FROM ? "
                + "AND last_seen_at >= clock_timestamp() - (? * interval '1 hour')",
            session.id(),
            session.selectedEmployee(),
            RETENTION_HOURS)
        == 1;
  }

  @Transactional
  void reset(DemoWorkspaceSession session) {
    int removed =
        jdbc.update(
            "DELETE FROM public.demo_workspace_sessions WHERE workspace_id = ? "
                + "AND cookie_hash = ? AND status = 'ready'",
            session.id(),
            session.cookieHash());
    if (removed == 1) dropSchema(session.schema());
  }

  private void rollbackInitialization(UUID id, String schema) {
    dropSchema(schema);
    jdbc.update("DELETE FROM public.demo_workspace_sessions WHERE workspace_id = ?", id);
  }

  private void cleanupExpired() {
    // Claim expired rows and drop their schemas in one transaction. A concurrent touch
    // either wins first or observes that the workspace has already been reclaimed.
    List<String> expired =
        jdbc.queryForList(
            """
        DELETE FROM public.demo_workspace_sessions WHERE workspace_id IN (
          SELECT workspace_id FROM public.demo_workspace_sessions
          WHERE (status <> 'ready' AND last_seen_at < clock_timestamp() - interval '10 minutes')
             OR (status = 'ready' AND last_seen_at < clock_timestamp() - (? * interval '1 hour'))
          ORDER BY last_seen_at LIMIT 16 FOR UPDATE SKIP LOCKED
        ) RETURNING schema_name
        """,
            String.class,
            RETENTION_HOURS);
    expired.forEach(this::dropSchema);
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
