package jp.example.attendance.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import jp.example.attendance.DisposablePostgres;
import org.junit.jupiter.api.Test;

class WorkspaceSchemaDataSourceIT {
  private final PublicDemoDataSourceConfiguration configuration =
      new PublicDemoDataSourceConfiguration();

  @Test
  void returnsTheSamePostgresConnectionToPublicBetweenWorkspaces() throws SQLException {
    try (var pool = singleConnectionPool()) {
      var source = configuration.demoWorkspaceDataSource(pool);
      var baseline = session(pool);
      assertThat(baseline.schema()).isEqualTo("public");

      // PostgreSQL provides two distinct schemas without needing to create any test objects.
      for (String schema : new String[] {"pg_catalog", "information_schema"}) {
        assertThat(inWorkspace(source, schema)).isEqualTo(new Session(baseline.pid(), schema));
        assertThat(session(pool)).isEqualTo(baseline);
      }
      assertThat(session(source)).isEqualTo(baseline);
    }
  }

  @Test
  void releasesTheConnectionWhenSchemaSelectionFails() throws SQLException {
    try (var pool = singleConnectionPool()) {
      var source = configuration.demoWorkspaceDataSource(pool);
      // The PostgreSQL driver rejects NUL when encoding the schema name.
      assertThatExceptionOfType(SQLException.class)
          .isThrownBy(() -> inWorkspace(source, "invalid\0schema"));
      assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
      assertThat(session(source).schema()).isEqualTo("public");
    }
  }

  private HikariDataSource singleConnectionPool() {
    var pool =
        configuration.physicalDataSource(
            DisposablePostgres.databaseUrl(),
            "attendance_it",
            DisposablePostgres.databasePassword());
    pool.setMaximumPoolSize(1);
    return pool;
  }

  private static Session inWorkspace(DataSource source, String schema) throws SQLException {
    DemoWorkspaceContext.set(new DemoWorkspaceContext.Workspace(UUID.randomUUID(), schema, "a"));
    try {
      return session(source);
    } finally {
      DemoWorkspaceContext.clear();
    }
  }

  private static Session session(DataSource source) throws SQLException {
    try (var connection = source.getConnection();
        var statement = connection.createStatement();
        var rows = statement.executeQuery("SELECT pg_backend_pid(), current_schema()")) {
      assertThat(rows.next()).isTrue();
      return new Session(rows.getInt(1), rows.getString(2));
    }
  }

  private record Session(int pid, String schema) {}
}
