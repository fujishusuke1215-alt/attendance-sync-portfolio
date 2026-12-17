package jp.example.attendance.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class DemoWorkspaceFilterTest {
  private final DemoWorkspaceSessions unavailable =
      new DemoWorkspaceSessions(null, null, null) {
        @Override
        Optional<DemoWorkspaceSession> find(String cookie) {
          throw new DataAccessResourceFailureException("private database details");
        }
      };

  private MockHttpServletResponse write(String path, String origin) throws Exception {
    return write(path, origin, unavailable);
  }

  private MockHttpServletResponse write(String path, String origin, DemoWorkspaceSessions sessions)
      throws Exception {
    var request = new MockHttpServletRequest("POST", path);
    request.addHeader("Host", "localhost");
    request.addHeader("X-Demo-Employee", "admin");
    if (origin != null) request.addHeader("Origin", origin);
    var response = new MockHttpServletResponse();
    new DemoWorkspaceFilter(sessions, null, new JsonMapper())
        .doFilter(
            request,
            response,
            (nextRequest, nextResponse) -> {
              throw new AssertionError("Unexpected request to MVC");
            });
    assertThat(response.getHeader("Set-Cookie")).isNull();
    assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    return response;
  }

  @Test
  void malformedOriginsAreDeniedBeforeUsingTheWorkspace() throws Exception {
    for (String origin :
        new String[] {
          null,
          "null",
          "",
          "//localhost",
          "relative",
          "http://localhost/extra",
          "https://localhost",
          "http://localhost:8888",
          "http://other.invalid",
          "http://localhost#part"
        }) {
      var denied = write("/demo/reset", origin);
      assertThat(denied.getStatus()).as("origin %s", origin).isEqualTo(403);
      assertThat(denied.getContentAsString()).contains("access_denied");
    }
  }

  @Test
  void databaseFailuresAreRecoverableAndDoNotClearTheSession() throws Exception {
    for (String path :
        new String[] {
          "/demo/reset", "/api/v1/me/check-ins", "/demo/session", "/demo/experience/office-check-in"
        }) {
      var failure = write(path, "http://localhost");
      assertThat(failure.getStatus()).as("path %s", path).isEqualTo(503);
      assertThat(failure.getContentAsString())
          .contains("demo_unavailable")
          .doesNotContain("database details");
    }
  }

  private final DemoWorkspaceSession sample =
      new DemoWorkspaceSession(
          UUID.randomUUID(), "demo_sample", "unused", "admin", "sample", true, 1);

  @Test
  void failingTouchOrResetDoesNotIssueOrExpireACookie() throws Exception {
    var failing =
        new DemoWorkspaceSessions(null, null, null) {
          @Override
          Optional<DemoWorkspaceSession> find(String value) {
            return Optional.of(sample);
          }

          @Override
          boolean touch(DemoWorkspaceSession session) {
            throw new DataAccessResourceFailureException("private details");
          }

          @Override
          void reset(DemoWorkspaceSession session) {
            throw new DataAccessResourceFailureException("private details");
          }
        };
    for (String path : new String[] {"/demo/reset", "/api/v1/me/check-ins"}) {
      var response = write(path, "http://localhost", failing);
      assertThat(response.getStatus()).isEqualTo(503);
      assertThat(response.getContentAsString())
          .contains("demo_unavailable")
          .doesNotContain("private details");
    }
  }

  @Test
  void httpsUsesSecureHttpOnlyCookiesOnCreationAndExplicitReset() throws Exception {
    var sessions =
        new DemoWorkspaceSessions(null, null, null) {
          @Override
          DemoWorkspaceSession open(String value) {
            return sample;
          }

          @Override
          Optional<DemoWorkspaceSession> find(String value) {
            return Optional.of(sample);
          }

          @Override
          void reset(DemoWorkspaceSession session) {
            assertThat(session).isSameAs(sample);
          }
        };
    var filter = new DemoWorkspaceFilter(sessions, null, new JsonMapper());
    for (boolean forwarded : new boolean[] {false, true}) {
      for (boolean reset : new boolean[] {false, true}) {
        var request =
            new MockHttpServletRequest(
                reset ? "POST" : "GET", reset ? "/demo/reset" : "/demo/session");
        request.addHeader("Host", "demo.example");
        request.addHeader("Origin", "https://demo.example");
        if (forwarded) request.addHeader("X-Forwarded-Proto", "https, http");
        else {
          request.setSecure(true);
          request.setScheme("https");
        }
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> assertThat(reset).isFalse());
        assertThat(response.getStatus()).isEqualTo(reset ? 204 : 200);
        assertThat(response.getHeader("Set-Cookie"))
            .contains(
                "HttpOnly",
                "Secure",
                "SameSite=Lax",
                "Path=/",
                reset ? "Max-Age=0" : "Max-Age=86400");
      }
    }
  }
}
