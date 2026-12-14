package jp.example.attendance.demo;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.AbstractDataSource;

/** Selects the current browser workspace schema whenever a pooled connection is borrowed. */
final class WorkspaceSchemaDataSource extends AbstractDataSource {
  private final DataSource delegate;

  WorkspaceSchemaDataSource(DataSource delegate) {
    this.delegate = delegate;
  }

  @Override
  public Connection getConnection() throws SQLException {
    return scope(delegate.getConnection());
  }

  @Override
  public Connection getConnection(String username, String password) throws SQLException {
    return scope(delegate.getConnection(username, password));
  }

  private static Connection scope(Connection connection) throws SQLException {
    DemoWorkspaceContext.Workspace workspace;
    try {
      workspace = DemoWorkspaceContext.current();
    } catch (IllegalStateException outsideRequest) {
      return connection;
    }
    String previousSchema = connection.getSchema();
    connection.setSchema(workspace.schema());
    return (Connection)
        Proxy.newProxyInstance(
            Connection.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, arguments) -> {
              if (method.getName().equals("close") && method.getParameterCount() == 0) {
                SQLException failure = null;
                try {
                  connection.setSchema(previousSchema);
                } catch (SQLException exception) {
                  failure = exception;
                }
                try {
                  connection.close();
                } catch (SQLException exception) {
                  if (failure == null) failure = exception;
                  else failure.addSuppressed(exception);
                }
                if (failure != null) throw failure;
                return null;
              }
              if (method.getName().equals("unwrap")
                  && arguments != null
                  && arguments.length == 1
                  && arguments[0] instanceof Class<?> type
                  && type.isInstance(proxy)) {
                return type.cast(proxy);
              }
              if (method.getName().equals("isWrapperFor")
                  && arguments != null
                  && arguments.length == 1
                  && arguments[0] instanceof Class<?> type
                  && type.isInstance(proxy)) {
                return true;
              }
              try {
                return method.invoke(connection, arguments);
              } catch (InvocationTargetException exception) {
                throw exception.getCause();
              }
            });
  }
}
