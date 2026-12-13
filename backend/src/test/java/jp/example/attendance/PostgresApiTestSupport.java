package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = {AttendanceApplication.class, PostgresApiTestSupport.TestClockConfiguration.class})
@ActiveProfiles("dev")
abstract class PostgresApiTestSupport {
  static final String BASE = "/api/v1/me/check-ins";
  static final String TODAY = BASE + "/today";
  static final String PERMISSIONS = "/api/v1/admin/permissions";
  static final String AUDIT = "/api/v1/admin/permission-audit";
  static final String PERMISSION_TARGET = "/api/v1/admin/employees/";
  static final String A_ID = "00000000-0000-4000-8000-000000000001";
  static final String B_ID = "00000000-0000-4000-8000-000000000002";
  static final String ADMIN_ID = "00000000-0000-4000-8000-000000000005";
  static final String SCOPED_ADMIN_ID = "00000000-0000-4000-8000-000000000006";
  static final String EMPLOYEE_A = "A".repeat(43);
  static final String EMPLOYEE_B = "B".repeat(43);
  static final String OBSERVER = "C".repeat(43);
  static final String MANAGER = "M".repeat(43);
  static final String ADMIN = "D".repeat(43);
  static final String SCOPED_ADMIN = "S".repeat(43);
  static final String UNASSIGNED_MANAGER = "U".repeat(43);
  static final String SECTION_MANAGER = "N".repeat(43);
  static final String DIVISION_HEAD = "H".repeat(43);
  static final String TEAM_LEAD = "T".repeat(43);
  static final String ORGANIZER = "E".repeat(43);
  static final String COMBINED = "F".repeat(43);
  static final String ZAC_PENDING = "P".repeat(43);
  static final String QR_TOKEN = "Q".repeat(22);
  static final String QR_PATH = "/api/v1/admin/attendance-qr";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  @LocalServerPort private int port;

  @Autowired JdbcClient jdbc;

  @Autowired TestClock clock;

  @Autowired private DataSource dataSource;

  @BeforeEach
  void resetTestState() {
    clock.set(Instant.EPOCH.toString());
    // The connection is restricted to the disposable database by databaseUrl().
    new ResourceDatabasePopulator(
            false,
            false,
            "UTF-8",
            new ClassPathResource("reset-demo-data.sql"),
            new ClassPathResource("db/dev/V3__seed_demo_organization.sql"),
            new ClassPathResource("db/dev/V9__seed_demo_event_organizers.sql"),
            new ClassPathResource("db/dev/V100__seed_demo_access_log_holiday.sql"),
            new ClassPathResource("db/dev/V101__seed_demo_organization_sync.sql"),
            new ClassPathResource("db/dev/V102__fictionalize_demo_organization.sql"))
        .execute(dataSource);
  }

  @DynamicPropertySource
  static void isolatedDatabaseAndCredentials(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", PostgresApiTestSupport::databaseUrl);
    registry.add("spring.datasource.username", () -> "attendance_it");
    registry.add("spring.datasource.password", PostgresApiTestSupport::databasePassword);
    registry.add("ATTENDANCE_DEV_TOKEN_A", () -> EMPLOYEE_A);
    registry.add("ATTENDANCE_DEV_TOKEN_B", () -> EMPLOYEE_B);
    registry.add("ATTENDANCE_DEV_TOKEN_OBSERVER", () -> OBSERVER);
    registry.add("ATTENDANCE_DEV_TOKEN_MANAGER", () -> MANAGER);
    registry.add("ATTENDANCE_DEV_TOKEN_ADMIN", () -> ADMIN);
    registry.add("ATTENDANCE_DEV_TOKEN_SCOPED_ADMIN", () -> SCOPED_ADMIN);
    registry.add("ATTENDANCE_DEV_TOKEN_UNASSIGNED", () -> UNASSIGNED_MANAGER);
    registry.add("ATTENDANCE_DEV_TOKEN_SECTION_MANAGER", () -> SECTION_MANAGER);
    registry.add("ATTENDANCE_DEV_TOKEN_DIVISION_HEAD", () -> DIVISION_HEAD);
    registry.add("ATTENDANCE_DEV_TOKEN_TEAM_LEAD", () -> TEAM_LEAD);
    registry.add("ATTENDANCE_DEV_TOKEN_ORGANIZER", () -> ORGANIZER);
    registry.add("ATTENDANCE_DEV_TOKEN_COMBINED", () -> COMBINED);
    registry.add("ATTENDANCE_DEV_TOKEN_ZAC_PENDING", () -> ZAC_PENDING);
    registry.add("ATTENDANCE_DEV_QR_KEY", () -> "A".repeat(43));
  }

  String issueQrToken() throws Exception {
    var response = send(QR_PATH, ADMIN, null, "POST");
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response).path("current").path("token").stringValue();
  }

  static String qrBody(String token) {
    return "{\"qrToken\":\"" + token + "\"}";
  }

  void assertProfile(String bearer, boolean administrator, boolean viewer) throws Exception {
    var response = send("/api/v1/me", bearer, null);
    assertThat(response.statusCode()).isEqualTo(200);
    var profile = body(response);
    assertThat(profile.path("administrator").booleanValue()).isEqualTo(administrator);
    assertThat(profile.path("canViewTeamAttendance").booleanValue()).isEqualTo(viewer);
  }

  static List<JsonNode> membersOf(HttpResponse<String> response) {
    var members = new ArrayList<JsonNode>();
    body(response).path("members").forEach(members::add);
    return members;
  }

  static void awaitWaitingStatements(Connection observer, String pattern)
      throws SQLException, InterruptedException {
    awaitWaitingStatements(observer, pattern, 2);
  }

  static void awaitWaitingStatements(Connection observer, String pattern, int required)
      throws SQLException, InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    try (var statement =
        observer.prepareStatement(
            """
            SELECT count(*) FROM pg_stat_activity
            WHERE datname = current_database()
            AND wait_event_type = 'Lock'
            AND query LIKE ?
            """)) {
      statement.setString(1, pattern);
      do {
        try (var rows = statement.executeQuery()) {
          if (rows.next() && rows.getInt(1) >= required) {
            return;
          }
        }
        Thread.sleep(25);
      } while (System.nanoTime() < deadline);
    }
    throw new AssertionError("Expected " + required + " blocked operations: " + pattern);
  }

  HttpResponse<String> send(String path, String bearer, String payload) throws Exception {
    return send(path, bearer, payload, payload == null ? "GET" : "POST");
  }

  HttpResponse<String> send(String path, String bearer, String payload, String method)
      throws Exception {
    try (var requestClient =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build()) {
      var request =
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
              .timeout(Duration.ofSeconds(12));
      if (bearer != null) {
        request.header("Authorization", "Bearer " + bearer);
      }
      if (payload != null) {
        request
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(payload));
      } else {
        request.method(method, HttpRequest.BodyPublishers.noBody());
      }
      return requestClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
  }

  HttpResponse<String> sendCsv(String path, String bearer, byte[] content) throws Exception {
    try (var requestClient =
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
      var request =
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
              .timeout(Duration.ofSeconds(20))
              .header("Content-Type", "text/csv")
              .header("Authorization", "Bearer " + bearer)
              .POST(HttpRequest.BodyPublishers.ofByteArray(content))
              .build();
      return requestClient.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }

  static JsonNode body(HttpResponse<String> response) {
    return JSON.readTree(response.body());
  }

  static void assertUnauthorized(HttpResponse<String> response) {
    assertProblem(response, 401, "authentication_required");
    assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
  }

  static void assertProblem(HttpResponse<String> response, int status, String code) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(value -> assertThat(value).startsWith("application/problem+json"));
    var problem = body(response);
    assertThat(problem.path("status").intValue()).isEqualTo(status);
    assertThat(problem.path("code").stringValue()).isEqualTo(code);
  }

  static Connection openDirectConnection() throws SQLException {
    return DriverManager.getConnection(databaseUrl(), "attendance_it", databasePassword());
  }

  static String databaseUrl() {
    String url = System.getenv("ATTENDANCE_IT_JDBC_URL");
    if (url == null
        || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/attendance_it_[0-9a-f]{32}")) {
      throw new IllegalStateException(
          "Run backend/scripts/test-postgres.ps1 to provision the test DB.");
    }
    return url;
  }

  static String databasePassword() {
    String password = System.getenv("ATTENDANCE_IT_DB_PASSWORD");
    if (password == null || !password.matches("[0-9A-F]{48}")) {
      throw new IllegalStateException("The disposable PostgreSQL password is missing.");
    }
    return password;
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class TestClockConfiguration {
    @Bean
    @Primary
    TestClock testClock() {
      return new TestClock();
    }
  }

  static final class TestClock extends Clock {
    private volatile Supplier<Instant> now = () -> Instant.EPOCH;

    void set(String dateTime) {
      Instant fixed = Instant.parse(dateTime);
      now = () -> fixed;
    }

    void advanceByMicrosecondsFrom(Instant start) {
      var offset = new AtomicLong();
      now = () -> start.plusNanos(offset.getAndIncrement() * 1_000);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(instant(), zone);
    }

    @Override
    public Instant instant() {
      return now.get();
    }
  }
}
