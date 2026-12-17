package jp.example.attendance.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.json.JsonMapper;

class BearerAuthenticationFilterTest {
  private MockHttpServletRequest request() {
    var request = new MockHttpServletRequest("GET", "/api/v1/me");
    request.addHeader("Authorization", "Bearer fictional-identity");
    return request;
  }

  @Test
  void databaseFailureDuringIdentityResolutionDoesNotReachMvcOrExposeConnectionDetails()
      throws Exception {
    for (RuntimeException cause :
        new RuntimeException[] {
          new DataAccessResourceFailureException("private details"),
          new CannotCreateTransactionException("private details")
        }) {
      IdentityProvider unavailable =
          token -> {
            throw cause;
          };
      var response = new MockHttpServletResponse();
      new BearerAuthenticationFilter(unavailable, new JsonMapper())
          .doFilter(
              request(),
              response,
              (req, res) -> {
                throw new AssertionError("Unverified identity reached MVC");
              });
      assertThat(response.getStatus()).isEqualTo(503);
      assertThat(response.getContentType()).startsWith("application/problem+json");
      assertThat(response.getContentAsString())
          .contains("database_unavailable")
          .doesNotContain("private details", "fictional-identity");
    }
  }

  @Test
  void downstreamExceptionsStayWithTheDownstreamHandler() {
    var filter = new BearerAuthenticationFilter(token -> Optional.empty(), new JsonMapper());
    var downstream = new DataAccessResourceFailureException("downstream");
    assertThatThrownBy(
            () ->
                filter.doFilter(
                    request(),
                    new MockHttpServletResponse(),
                    (req, res) -> {
                      throw downstream;
                    }))
        .isSameAs(downstream);
  }
}
