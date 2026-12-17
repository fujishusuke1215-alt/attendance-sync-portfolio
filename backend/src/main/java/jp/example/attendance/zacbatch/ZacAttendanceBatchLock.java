package jp.example.attendance.zacbatch;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A session advisory lock prevents two batch processes from claiming the same attendance rows. */
@Component
class ZacAttendanceBatchLock {
  private static final String TRY_LOCK =
      """
      SELECT oid::int, pg_try_advisory_lock(oid::int, ?)
      FROM pg_catalog.pg_namespace WHERE nspname = current_schema()
      """;
  private static final int LOCK_ID = 314159;

  private final DataSource dataSource;

  ZacAttendanceBatchLock(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  Optional<Lease> tryAcquire() {
    if (TransactionSynchronizationManager.hasResource(dataSource)) {
      throw new IllegalStateException("A batch must start outside an existing transaction.");
    }
    Connection connection;
    try {
      connection = dataSource.getConnection();
    } catch (SQLException exception) {
      throw new IllegalStateException("Could not acquire the PostgreSQL batch lock.", exception);
    }

    try (var statement = connection.prepareStatement(TRY_LOCK)) {
      statement.setInt(1, LOCK_ID);
      try (var result = statement.executeQuery()) {
        if (!result.next()) throw new SQLException("Missing batch schema.");
        if (result.getBoolean(2)) return Optional.of(new Lease(connection, result.getInt(1)));
      }
    } catch (SQLException | RuntimeException exception) {
      try (connection) {
        abort(connection, exception);
      } catch (SQLException closeException) {
        exception.addSuppressed(closeException);
      }
      throw new IllegalStateException("Could not acquire the PostgreSQL batch lock.", exception);
    }

    try {
      connection.close();
    } catch (SQLException exception) {
      throw new IllegalStateException(
          "Could not close the unclaimed batch lock connection.", exception);
    }
    return Optional.empty();
  }

  // An indeterminate lock state must not survive a return to the connection pool.
  private static void abort(Connection connection, Exception failure) {
    try {
      connection.abort(Runnable::run);
    } catch (SQLException | RuntimeException abortFailure) {
      failure.addSuppressed(abortFailure);
    }
  }

  final class Lease implements AutoCloseable {
    private final Connection connection;
    private final int schemaOid;
    private boolean closed;

    private Lease(Connection connection, int schemaOid) {
      this.connection = connection;
      this.schemaOid = schemaOid;
    }

    <T> T onConnection(Supplier<T> work) {
      // Both Spring JDBC transactions and the final read reuse the session holding the lock.
      TransactionSynchronizationManager.bindResource(dataSource, new ConnectionHolder(connection));
      try {
        return work.get();
      } finally {
        TransactionSynchronizationManager.unbindResource(dataSource);
      }
    }

    @Override
    public void close() {
      if (closed) return;
      closed = true;
      try (connection) {
        try (var statement = connection.prepareStatement("SELECT pg_advisory_unlock(?, ?)")) {
          statement.setInt(1, schemaOid);
          statement.setInt(2, LOCK_ID);
          try (var result = statement.executeQuery()) {
            if (!result.next() || !result.getBoolean(1)) {
              throw new SQLException("The batch session no longer holds its lock.");
            }
          }
        } catch (SQLException | RuntimeException exception) {
          abort(connection, exception);
          throw exception;
        }
      } catch (SQLException exception) {
        throw new IllegalStateException("Could not release the PostgreSQL batch lock.", exception);
      }
    }
  }
}
