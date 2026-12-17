package jp.example.attendance.demo;

import java.util.Optional;
import java.util.UUID;

/** Request-local schema and actor selection for an isolated browser demo workspace. */
final class DemoWorkspaceContext {
  private static final ThreadLocal<Workspace> CURRENT = new ThreadLocal<>();

  private DemoWorkspaceContext() {}

  static Optional<Workspace> find() {
    return Optional.ofNullable(CURRENT.get());
  }

  static void set(Workspace workspace) {
    CURRENT.set(workspace);
  }

  static void clear() {
    CURRENT.remove();
  }

  record Workspace(UUID id, String schema, String actor) {}
}
