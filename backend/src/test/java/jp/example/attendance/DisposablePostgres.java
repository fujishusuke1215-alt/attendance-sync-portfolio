package jp.example.attendance;

import org.springframework.test.context.DynamicPropertyRegistry;

/** Restricts integration tests to the temporary database created by test-postgres.ps1. */
public final class DisposablePostgres {
  private DisposablePostgres() {}

  public static void configure(DynamicPropertyRegistry registry) {
    // Flyway and Hikari can each override the primary URL. All three must be disposable.
    registry.add("spring.datasource.url", DisposablePostgres::databaseUrl);
    registry.add("spring.datasource.username", () -> "attendance_it");
    registry.add("spring.datasource.password", DisposablePostgres::databasePassword);
    registry.add("spring.datasource.hikari.jdbc-url", DisposablePostgres::databaseUrl);
    registry.add("spring.flyway.url", DisposablePostgres::databaseUrl);
    registry.add("spring.flyway.user", () -> "attendance_it");
    registry.add("spring.flyway.password", DisposablePostgres::databasePassword);
  }

  public static String databaseUrl() {
    String url = System.getenv("ATTENDANCE_IT_JDBC_URL");
    if (url == null
        || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/attendance_it_[0-9a-f]{32}")) {
      throw new IllegalStateException(
          "Run backend/scripts/test-postgres.ps1 to provision the test DB.");
    }
    return url;
  }

  public static String databasePassword() {
    String password = System.getenv("ATTENDANCE_IT_DB_PASSWORD");
    if (password == null || !password.matches("[0-9A-F]{48}")) {
      throw new IllegalStateException("The disposable PostgreSQL password is missing.");
    }
    return password;
  }
}
