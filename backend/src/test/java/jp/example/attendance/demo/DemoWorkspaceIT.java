package jp.example.attendance.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import jp.example.attendance.AttendanceApplication;
import jp.example.attendance.DisposablePostgres;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.organization.OrganizationSyncService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

@SpringBootTest(
    args = {"--spring.config.location=classpath:/", "--server.address=127.0.0.1"},
    classes = {AttendanceApplication.class, DemoWorkspaceIT.ClockConfiguration.class},
    properties = "spring.flyway.locations=classpath:db/migration,classpath:db/dev")
@ActiveProfiles("public-demo")
class DemoWorkspaceIT {
  private static final Identity ADMIN =
      new Identity(DemoAccountDirectory.employeeId("admin").orElseThrow(), true);
  private final UUID pending = UUID.randomUUID();
  private DemoWorkspaceSession workspace;
  @Autowired DemoWorkspaceSessions sessions;
  @Autowired DemoDataController data;
  @Autowired OrganizationSyncService sync;
  @Autowired AdministratorAccess administrators;
  @Autowired TransactionTemplate transaction;
  @Autowired JdbcTemplate jdbc;

  @DynamicPropertySource
  static void disposableDatabase(DynamicPropertyRegistry registry) {
    DisposablePostgres.configure(registry);
    registry.add("ATTENDANCE_DEMO_TOKEN_KEY", () -> "A".repeat(43));
    registry.add("ATTENDANCE_DEMO_QR_KEY", () -> "B".repeat(42) + "A");
  }

  @BeforeEach
  void createWorkspace() {
    workspace = sessions.open(null);
    DemoWorkspaceContext.set(workspace.context());
  }

  @AfterEach
  void removeWorkspace() {
    DemoWorkspaceContext.clear();
    if (workspace != null) sessions.reset(workspace);
  }

  private void preparePendingPunch() {
    jdbc.update(
        """
        INSERT INTO employee_external_identities
          (id,tenant_id,object_id,state,verified_email_normalized,display_name)
        VALUES (?, '10000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000011',
          'pending','new.hire@example.invalid','架空の新入社員')
        """,
        pending);
    jdbc.update(
        "INSERT INTO attendance_check_ins VALUES (?, '2027-01-01','2027-01-01 00:00:01+09')",
        pending);
  }

  @Test
  void newYearUsesThePreviousJstMonthAndNeverInventsAnExistingTime() {
    preparePendingPunch();
    var result = data.seed(ADMIN);
    assertThat(result.outcome()).isEqualTo("created");
    assertThat(result.date()).isEqualTo(LocalDate.of(2026, 12, 31));
    assertThat(result.checkedAt().toInstant()).isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
    jdbc.update(
        "UPDATE attendance_check_ins SET checked_at='2026-12-31 08:17:21+09' WHERE employee_id=? AND attendance_date='2026-12-31'",
        pending);
    var existing = data.seed(ADMIN);
    assertThat(existing.outcome()).isEqualTo("already_present");
    assertThat(existing.checkedAt().toInstant()).isEqualTo(Instant.parse("2026-12-30T23:17:21Z"));
  }

  @Test
  void aSeedQueuedBehindSyncCannotAddHistoryForTheOldIdentity() throws Exception {
    sync.synchronize(ADMIN.employeeId());
    preparePendingPunch();
    assertThat(afterAssignmentChange(() -> sync.synchronize(ADMIN.employeeId())).outcome())
        .isEqualTo("pending_identity_required");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM attendance_check_ins WHERE employee_id=?",
                Integer.class,
                pending))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM attendance_check_ins c JOIN employees e ON c.employee_id=e.id WHERE e.source_employee_code='DEMO-011'",
                Integer.class))
        .isOne();
  }

  @Test
  void queuedSeedRechecksTheCurrentAdministrator() {
    preparePendingPunch();
    assertThatThrownBy(
            () ->
                afterAssignmentChange(
                    () ->
                        jdbc.update(
                            "DELETE FROM employee_administrators WHERE employee_id=?",
                            ADMIN.employeeId())))
        .hasCauseInstanceOf(ErrorResponseException.class);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM attendance_check_ins WHERE employee_id=?",
                Integer.class,
                pending))
        .isOne();
  }

  private DemoPendingCheckInSeeder.Result afterAssignmentChange(Runnable change) throws Exception {
    try (var workers = Executors.newSingleThreadExecutor()) {
      var queued =
          transaction.execute(
              status -> {
                administrators.lockAssignmentsForChange();
                var request =
                    workers.submit(
                        () -> {
                          DemoWorkspaceContext.set(workspace.context());
                          try {
                            return data.seed(ADMIN);
                          } finally {
                            DemoWorkspaceContext.clear();
                          }
                        });
                long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!request.isDone()
                    && !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                            """
          SELECT EXISTS (SELECT 1 FROM pg_locks WHERE relation='employee_administrators'::regclass
                         AND NOT granted)
          """,
                            Boolean.class))) {
                  if (System.nanoTime() > limit)
                    throw new AssertionError("No waiting administrator operation");
                  java.util.concurrent.locks.LockSupport.parkNanos(
                      TimeUnit.MILLISECONDS.toNanos(20));
                }
                change.run();
                return request;
              });
      return queued.get(10, TimeUnit.SECONDS);
    }
  }

  @Test
  void expiredSessionCannotBeRevivedByAPreviouslyStartedRequest() {
    DemoWorkspaceContext.clear();
    var stale = sessions.find(workspace.cookieValue()).orElseThrow();
    jdbc.update(
        "UPDATE public.demo_workspace_sessions SET last_seen_at=clock_timestamp() - interval '25 hours' WHERE workspace_id=?",
        workspace.id());
    sessions.touch(stale);
    assertThat(sessions.find(workspace.cookieValue())).isEmpty();
    var replacement = sessions.open(workspace.cookieValue());
    try {
      assertThat(replacement.id()).isNotEqualTo(workspace.id());
      assertThat(schemaExists(workspace.schema())).isFalse();
      assertThat(schemaExists(replacement.schema())).isTrue();
      sessions.reset(workspace);
      assertThat(sessions.find(replacement.cookieValue())).isPresent();
    } finally {
      sessions.reset(replacement);
    }
  }

  @Test
  void fourColdStartsDoNotExhaustThePublicConnectionPool() throws Exception {
    DemoWorkspaceContext.clear();
    var created = new java.util.concurrent.ConcurrentLinkedQueue<DemoWorkspaceSession>();
    try (var workers = Executors.newFixedThreadPool(4)) {
      var gate = new java.util.concurrent.CyclicBarrier(4);
      var requests =
          java.util.stream.IntStream.range(0, 4)
              .mapToObj(
                  i ->
                      workers.submit(
                          () -> {
                            gate.await(5, TimeUnit.SECONDS);
                            var opened = sessions.open(null);
                            created.add(opened);
                            return opened.schema();
                          }))
              .toList();
      var distinct = new java.util.HashSet<String>();
      for (var request : requests) distinct.add(request.get(45, TimeUnit.SECONDS));
      assertThat(distinct).hasSize(4);
    } finally {
      created.forEach(sessions::reset);
    }
    assertThat(sessions.find(workspace.cookieValue())).isPresent();
  }

  @Test
  void capacityIncludesReservationsAndOnlyReclaimsAbandonedOnes() {
    DemoWorkspaceContext.clear();
    var reservations = new java.util.ArrayList<UUID>();
    try {
      for (int i = 0; i < 31; i++) {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().replace("-", "");
        jdbc.update(
            """
            INSERT INTO public.demo_workspace_sessions (workspace_id, cookie_hash, schema_name, status)
            VALUES (?, ?, ?, 'initializing')
            """,
            id,
            suffix.repeat(2),
            "demo_" + suffix);
        reservations.add(id);
      }
      assertThatThrownBy(() -> sessions.open(null))
          .isInstanceOf(DemoWorkspaceSessions.DemoWorkspaceCapacityException.class);
      jdbc.update(
          """
          UPDATE public.demo_workspace_sessions SET last_seen_at=clock_timestamp() - interval '11 minutes'
          WHERE workspace_id=?
          """,
          reservations.getFirst());
      var admitted = sessions.open(null);
      try {
        assertThat(sessions.find(workspace.cookieValue())).isPresent();
        assertThat(admitted.newWorkspace()).isTrue();
        assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM public.demo_workspace_sessions WHERE workspace_id=?",
                    Integer.class,
                    reservations.getFirst()))
            .isZero();
      } finally {
        sessions.reset(admitted);
      }
    } finally {
      reservations.forEach(
          id -> jdbc.update("DELETE FROM public.demo_workspace_sessions WHERE workspace_id=?", id));
    }
  }

  @Test
  void newBrowserWorkspaceAgreesWithAllIndividualFlywayScripts(
      @Autowired @Qualifier("physicalDataSource") DataSource source) {
    DemoWorkspaceContext.clear();
    String reference = "reference_" + UUID.randomUUID().toString().replace("-", "");
    try {
      var baseline =
          Flyway.configure()
              .dataSource(source)
              .schemas(reference)
              .defaultSchema(reference)
              .locations("classpath:db/migration", "classpath:db/dev", "classpath:db/public-demo")
              .load()
              .migrate();
      assertThat(baseline.migrationsExecuted).isEqualTo(29);
      assertThat(
              jdbc.queryForList(
                  "SELECT version FROM "
                      + workspace.schema()
                      + ".flyway_schema_history WHERE success AND version IS NOT NULL",
                  String.class))
          .containsExactly("107");
      var expected = DemoSchemaSnapshot.read(jdbc, reference);
      assertThat(expected.rows())
          .containsKeys("employees", "event_attendances", "access_log_entries");
      var actual = DemoSchemaSnapshot.read(jdbc, workspace.schema());
      assertThat(actual.definitions()).isEqualTo(expected.definitions());
      assertThat(actual.organization()).isEqualTo(expected.organization());
      // Only date-dependent fixtures can vary if the two builds straddle midnight in Japan.
      if (Boolean.TRUE.equals(
          jdbc.queryForObject(
              """
          SELECT (created_at AT TIME ZONE 'Asia/Tokyo')::date =
                 (clock_timestamp() AT TIME ZONE 'Asia/Tokyo')::date
          FROM public.demo_workspace_sessions WHERE workspace_id = ?
          """,
              Boolean.class,
              workspace.id()))) {
        assertThat(actual.rows()).isEqualTo(expected.rows());
      }
    } finally {
      jdbc.execute("DROP SCHEMA IF EXISTS " + reference + " CASCADE");
    }
  }

  @Test
  void midnightDuringInitializationReplacesOnlyTheUnpublishedWorkspace() {
    DemoWorkspaceContext.clear();
    jdbc.execute("CREATE TABLE public.test_first_reservation (original text)");
    try {
      installReservationTrigger(
          """
          IF NOT EXISTS (SELECT FROM public.test_first_reservation) THEN
              INSERT INTO public.test_first_reservation VALUES (NEW.schema_name);
              NEW.created_at := clock_timestamp() - interval '1 day';
          END IF;
          """);
      var afterMidnight = sessions.open(null);
      try {
        var abandoned =
            jdbc.queryForObject("SELECT original FROM public.test_first_reservation", String.class);
        assertThat(abandoned).isNotEqualTo(afterMidnight.schema());
        assertThat(schemaExists(abandoned)).isFalse();
        assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM public.demo_workspace_sessions WHERE schema_name=?",
                    Integer.class,
                    abandoned))
            .isZero();
        assertThat(sessions.find(afterMidnight.cookieValue())).isPresent();
        assertThat(sessions.find(workspace.cookieValue())).isPresent();
      } finally {
        sessions.reset(afterMidnight);
      }
    } finally {
      dropReservationTrigger();
      jdbc.execute("DROP TABLE public.test_first_reservation");
    }
  }

  @Test
  void failedProvisioningLeavesNeitherSchemaNorReservationAndCanRetry() {
    DemoWorkspaceContext.clear();
    var before = allocatedSchemas();
    try {
      installReservationTrigger(
          """
          IF NEW.status = 'ready' THEN RAISE EXCEPTION 'fixture rejects publication'; END IF;
          """);
      assertThatThrownBy(() -> sessions.open(null)).isInstanceOf(DataAccessException.class);
      assertThat(allocatedSchemas()).isEqualTo(before);
      assertThat(sessions.find(workspace.cookieValue())).isPresent();
    } finally {
      dropReservationTrigger();
    }
    var retry = sessions.open(null);
    try {
      assertThat(sessions.find(retry.cookieValue())).isPresent();
    } finally {
      sessions.reset(retry);
    }
  }

  private java.util.List<String> allocatedSchemas() {
    return jdbc.queryForList(
        """
        SELECT nspname FROM pg_namespace WHERE nspname ~ '^demo_[0-9a-f]{32}$'
        UNION ALL SELECT schema_name FROM public.demo_workspace_sessions
        ORDER BY 1
        """,
        String.class);
  }

  private void installReservationTrigger(String body) {
    jdbc.execute(
        "CREATE FUNCTION public.test_reservation() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
            + body
            + " RETURN NEW; END; $$");
    jdbc.execute(
        """
        CREATE TRIGGER test_reservation BEFORE INSERT OR UPDATE OF status
        ON public.demo_workspace_sessions FOR EACH ROW EXECUTE FUNCTION public.test_reservation()
        """);
  }

  private void dropReservationTrigger() {
    jdbc.execute("DROP TRIGGER IF EXISTS test_reservation ON public.demo_workspace_sessions");
    jdbc.execute("DROP FUNCTION IF EXISTS public.test_reservation()");
  }

  private boolean schemaExists(String schema) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject("SELECT to_regnamespace(?) IS NOT NULL", Boolean.class, schema));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class ClockConfiguration {
    @Bean
    @Primary
    Clock fixedClock() {
      return Clock.fixed(Instant.parse("2026-12-31T15:00:02Z"), ZoneOffset.UTC);
    }
  }
}
