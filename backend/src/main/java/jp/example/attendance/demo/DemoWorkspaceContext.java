package jp.example.attendance.demo;

import java.util.UUID;

/** Request-local schema and actor selection for an isolated browser demo workspace. */
public final class DemoWorkspaceContext {
  private static final ThreadLocal<Workspace> CURRENT = new ThreadLocal<>();

  private DemoWorkspaceContext() {}

  public static Workspace current() {
    Workspace workspace = CURRENT.get();
    if (workspace == null) throw new IllegalStateException("No demo workspace is active.");
    return workspace;
  }

  static void set(Workspace workspace) {
    CURRENT.set(workspace);
  }

  static void clear() {
    CURRENT.remove();
  }

  public record Workspace(UUID id, String schema, String actor) {}
}
