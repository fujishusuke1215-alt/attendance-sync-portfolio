package jp.example.attendance.demo;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.regex.Pattern;
import org.springframework.jdbc.datasource.AbstractDataSource;

/** Hikari restores the configured default schema when a workspace connection is returned. */
final class WorkspaceSchemaDataSource extends AbstractDataSource {
  static final String DEFAULT_SCHEMA = "public";
  // A transaction pool can move the next statement to a different PostgreSQL session.
  // Match Neon's pooled host label only, including secondary hosts in a JDBC failover URL.
  private static final Pattern TRANSACTION_POOL =
      Pattern.compile("(?i)^jdbc:postgresql://(?:[^/?#]*,)?ep-[a-z0-9-]+-pooler(?:[.:,/?]|$)");

  private final HikariDataSource pool;

  WorkspaceSchemaDataSource(HikariDataSource pool) {
    if (!DEFAULT_SCHEMA.equals(pool.getSchema())) {
      throw new IllegalStateException("The demo pool must reset connections to the public schema.");
    }
    if (TRANSACTION_POOL.matcher(pool.getJdbcUrl()).find()) {
      throw new IllegalStateException(
          "Browser workspaces require a direct PostgreSQL connection for schema and session locks.");
    }
    this.pool = pool;
  }

  @Override
  public Connection getConnection() throws SQLException {
    return scope(pool.getConnection());
  }

  @Override
  public Connection getConnection(String username, String password) throws SQLException {
    return scope(pool.getConnection(username, password));
  }

  private static Connection scope(Connection connection) throws SQLException {
    try {
      var workspace = DemoWorkspaceContext.find();
      if (workspace.isPresent()) connection.setSchema(workspace.get().schema());
      return connection;
    } catch (SQLException | RuntimeException | Error failure) {
      try {
        connection.close();
      } catch (SQLException | RuntimeException | Error closeFailure) {
        failure.addSuppressed(closeFailure);
      }
      throw failure;
    }
  }
}
