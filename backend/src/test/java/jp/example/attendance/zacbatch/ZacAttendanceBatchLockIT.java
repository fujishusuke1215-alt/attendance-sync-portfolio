package jp.example.attendance.zacbatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import java.net.http.HttpClient;
import java.util.UUID;
import jp.example.attendance.DisposablePostgres;
import jp.example.attendance.identity.OrganizationSnapshotLock;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.UserCredentialsDataSourceAdapter;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ZacAttendanceBatchLockIT {
  @Test
  void blocksAnotherRunOnlyWithinTheSameSchema() {
    var first = lockFor("public");
    var second = lockFor("information_schema");
    var firstRun = first.tryAcquire().orElseThrow();
    try (firstRun) {
      assertThat(first.tryAcquire()).isEmpty();
      var otherRun = second.tryAcquire().orElseThrow();
      try (otherRun) {
        assertThat(second.tryAcquire()).isEmpty();
      }
    }
    first.tryAcquire().orElseThrow().close();
  }

  @Test
  void aBatchFinishesWithOneAvailableConnectionAndReleasesTheSessionLock() throws Exception {
    var schema = "batch_test_" + UUID.randomUUID().toString().replace("-", "");
    var url = DisposablePostgres.databaseUrl();
    var password = DisposablePostgres.databasePassword();
    var json = JsonMapper.builder().build();
    try (var db = pool(schema, 1);
        var receiver = new PublicDemoZacMockServer(json);
        var http = HttpClient.newHttpClient()) {
      Flyway.configure()
          .dataSource(url, "attendance_it", password)
          .schemas(schema)
          .defaultSchema(schema)
          .locations("classpath:db/migration")
          .load()
          .migrate();
      var jdbc = JdbcClient.create(db);
      var lock = new ZacAttendanceBatchLock(db);
      var manager = new JdbcTransactionManager(db);
      var batch =
          new ZacAttendanceBatchService(
              new ZacAttendanceBatchRepository(jdbc),
              new OrganizationSnapshotLock(new JdbcTemplate(db)),
              lock,
              new ZacAttendanceClient(receiver.baseUrl(), http, json),
              manager);
      assertThatThrownBy(
              () -> new TransactionTemplate(manager).executeWithoutResult(tx -> batch.runOnce()))
          .isInstanceOf(IllegalStateException.class);
      assertThat(batch.runOnce().submitted()).isZero();
      assertThat(batch.runOnce().submitted()).isZero();
      assertThat(
              jdbc.sql("SELECT count(*) FROM zac_attendance_sync_runs WHERE status='completed'")
                  .query(Integer.class)
                  .single())
          .isEqualTo(2);
      jdbc.sql(
              """
              WITH employee AS (
                  INSERT INTO employees (id, display_name, source_employee_code)
                  VALUES (:id, 'Batch test', 'DEMO-001') RETURNING id
              )
              INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)
              SELECT id, DATE '2026-01-07', TIMESTAMPTZ '2026-01-07 10:00:00+09' FROM employee
              """)
          .param("id", UUID.randomUUID())
          .update();
      assertThat(batch.runOnce().succeeded()).isOne();
      assertThat(batch.runOnce().submitted()).isZero();
      assertThat(TransactionSynchronizationManager.hasResource(db)).isFalse();
      assertThat(db.getHikariPoolMXBean().getActiveConnections()).isZero();
      lockFor(schema).tryAcquire().orElseThrow().close();
    } finally {
      var source = new DriverManagerDataSource(url, "attendance_it", password);
      new JdbcTemplate(source).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void twoSchemasCanUseTheWholePoolAndReleaseTheOriginalLockAfterFailure() {
    try (var db = pool("public", 2)) {
      var other = new UserCredentialsDataSourceAdapter();
      other.setTargetDataSource(db);
      other.setSchema("information_schema");
      var first = new ZacAttendanceBatchLock(db).tryAcquire().orElseThrow();
      try (first) {
        var second = new ZacAttendanceBatchLock(other).tryAcquire().orElseThrow();
        try (second) {
          assertThat(db.getHikariPoolMXBean().getActiveConnections()).isEqualTo(2);
          var schema =
              second.onConnection(
                  () ->
                      JdbcClient.create(other)
                          .sql("SELECT current_schema()")
                          .query(String.class)
                          .single());
          assertThat(schema).isEqualTo("information_schema");
          assertThatThrownBy(
                  () ->
                      first.onConnection(
                          () -> {
                            new JdbcTemplate(db)
                                .execute(
                                    (ConnectionCallback<Void>)
                                        connection -> {
                                          connection.setSchema("pg_catalog");
                                          return null;
                                        });
                            throw new IllegalStateException("Injected failure");
                          }))
              .isInstanceOf(IllegalStateException.class)
              .hasMessage("Injected failure");
        }
      }
      assertThat(TransactionSynchronizationManager.hasResource(db)).isFalse();
      assertThat(TransactionSynchronizationManager.hasResource(other)).isFalse();
      assertThat(db.getHikariPoolMXBean().getActiveConnections()).isZero();
      lockFor("public").tryAcquire().orElseThrow().close();
      lockFor("information_schema").tryAcquire().orElseThrow().close();
    }
  }

  private static HikariDataSource pool(String schema, int size) {
    var db = new HikariDataSource();
    db.setUsername("attendance_it");
    db.setPassword(DisposablePostgres.databasePassword());
    db.setJdbcUrl(DisposablePostgres.databaseUrl());
    db.setMaximumPoolSize(size);
    db.setConnectionTimeout(1200);
    db.setSchema(schema);
    return db;
  }

  private static ZacAttendanceBatchLock lockFor(String schema) {
    var dataSource =
        new DriverManagerDataSource(
            DisposablePostgres.databaseUrl(),
            "attendance_it",
            DisposablePostgres.databasePassword());
    dataSource.setSchema(schema);
    return new ZacAttendanceBatchLock(dataSource);
  }
}
