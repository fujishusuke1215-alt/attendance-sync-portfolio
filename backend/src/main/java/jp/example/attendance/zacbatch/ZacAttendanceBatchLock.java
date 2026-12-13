package jp.example.attendance.zacbatch;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/** A session advisory lock prevents two batch processes from claiming the same attendance rows. */
@Component
class ZacAttendanceBatchLock {
  private static final int LOCK_NAMESPACE = 271828;
  private static final int LOCK_ID = 314159;

  private final DataSource dataSource;

  ZacAttendanceBatchLock(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  Optional<Lease> tryAcquire() {
    Connection connection;
    try {
      connection = dataSource.getConnection();
    } catch (SQLException exception) {
      throw new IllegalStateException("Could not acquire the PostgreSQL batch lock.", exception);
    }

    final boolean acquired;
    try (var statement = connection.prepareStatement("SELECT pg_try_advisory_lock(?, ?)")) {
      statement.setInt(1, LOCK_NAMESPACE);
      statement.setInt(2, LOCK_ID);
      try (var result = statement.executeQuery()) {
        acquired = result.next() && result.getBoolean(1);
      }
    } catch (SQLException exception) {
      try {
        connection.close();
      } catch (SQLException closeException) {
        exception.addSuppressed(closeException);
      }
      throw new IllegalStateException("Could not acquire the PostgreSQL batch lock.", exception);
    }

    if (acquired) return Optional.of(new Lease(connection));
    try {
      connection.close();
    } catch (SQLException exception) {
      throw new IllegalStateException(
          "Could not close the unclaimed batch lock connection.", exception);
    }
    return Optional.empty();
  }

  final class Lease implements AutoCloseable {
    private final Connection connection;
    private boolean closed;

    private Lease(Connection connection) {
      this.connection = connection;
    }

    @Override
    public void close() {
      if (closed) return;
      closed = true;
      try {
        try (var statement = connection.prepareStatement("SELECT pg_advisory_unlock(?, ?)")) {
          statement.setInt(1, LOCK_NAMESPACE);
          statement.setInt(2, LOCK_ID);
          statement.execute();
        }
      } catch (SQLException exception) {
        throw new IllegalStateException("Could not release the PostgreSQL batch lock.", exception);
      } finally {
        try {
          connection.close();
        } catch (SQLException exception) {
          throw new IllegalStateException(
              "Could not close the PostgreSQL batch lock connection.", exception);
        }
      }
    }
  }
}
