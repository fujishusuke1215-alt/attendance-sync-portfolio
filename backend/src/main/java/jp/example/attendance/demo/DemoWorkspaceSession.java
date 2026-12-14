package jp.example.attendance.demo;

import java.util.UUID;

record DemoWorkspaceSession(
    UUID id, String schema, String cookieHash, String selectedEmployee, String cookieValue) {
  DemoWorkspaceContext.Workspace context() {
    return new DemoWorkspaceContext.Workspace(id, schema, selectedEmployee);
  }
}
