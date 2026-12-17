package jp.example.attendance.demo;

import jp.example.attendance.web.ApiProblems;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/demo/session")
@Profile("public-demo")
class DemoSessionController {
  private final DemoWorkspaceSessions sessions;
  private final JdbcClient jdbc;

  DemoSessionController(DemoWorkspaceSessions sessions, JdbcClient jdbc) {
    this.sessions = sessions;
    this.jdbc = jdbc;
  }

  @GetMapping
  Session current(
      @RequestAttribute(DemoWorkspaceFilter.SESSION_ATTRIBUTE) DemoWorkspaceSession session) {
    return session(session.selectedEmployee(), session);
  }

  @PostMapping
  Session select(
      @RequestAttribute(DemoWorkspaceFilter.SESSION_ATTRIBUTE) DemoWorkspaceSession session,
      @RequestBody JsonNode body) {
    if (body == null || !body.isObject() || !body.has("employee")) throw invalidRequest();
    JsonNode value = body.get("employee");
    String employee = value == null || value.isNull() ? null : value.asString(null);
    if (employee == null && value != null && !value.isNull()) throw invalidRequest();
    if (employee != null && !DemoAccountDirectory.contains(employee)) throw invalidRequest();
    if (!sessions.selectEmployee(session, employee)) {
      throw new ErrorResponseException(
          HttpStatus.UNAUTHORIZED,
          ApiProblems.create(
              HttpStatus.UNAUTHORIZED, "demo_session_required", "Reopen the demo session."),
          null);
    }
    return session(employee, session);
  }

  private Session session(String employee, DemoWorkspaceSession workspace) {
    boolean currentSamples =
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM flyway_schema_history "
                    + "WHERE version = :version AND success)")
            .param("version", FreshDemoMigration.VERSION)
            .query(Boolean.class)
            .single();
    return new Session(
        employee,
        true,
        true,
        !workspace.newWorkspace(),
        currentSamples,
        workspace.initializedMillis());
  }

  private static ErrorResponseException invalidRequest() {
    HttpStatus status = HttpStatus.BAD_REQUEST;
    return new ErrorResponseException(
        status,
        ApiProblems.create(status, "invalid_request", "Choose a fictional demo account."),
        null);
  }

  record Session(
      String employee,
      boolean managementEnabled,
      boolean publicDemo,
      boolean resumeAvailable,
      boolean currentSampleData,
      long initializedMillis) {}
}
