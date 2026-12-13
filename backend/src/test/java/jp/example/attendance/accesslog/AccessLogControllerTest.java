package jp.example.attendance.accesslog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.ErrorResponseException;

class AccessLogControllerTest {
  @Test
  void acceptsARequestAtTheTwentyMibLimit() {
    var request = new MockHttpServletRequest();
    request.setContent(new byte[20 * 1024 * 1024]);

    assertThat(AccessLogController.readLimited(request)).hasSize(20 * 1024 * 1024);
  }

  @Test
  void rejectsARequestAboveTheTwentyMibLimitWithoutReadingItsBody() {
    var request = new MockHttpServletRequest();
    request.setContent(new byte[20 * 1024 * 1024 + 1]);

    assertTooLarge(request);
  }

  @Test
  void rejectsAChunkedBodyAboveTheTwentyMibLimitWhileReading() {
    var request =
        new MockHttpServletRequest() {
          @Override
          public long getContentLengthLong() {
            return -1;
          }
        };
    request.setContent(new byte[20 * 1024 * 1024 + 1]);

    assertTooLarge(request);
  }

  private static void assertTooLarge(MockHttpServletRequest request) {
    assertThatThrownBy(() -> AccessLogController.readLimited(request))
        .isInstanceOfSatisfying(
            ErrorResponseException.class,
            error -> {
              assertThat(error.getStatusCode().value()).isEqualTo(413);
              assertThat(error.getBody().getProperties())
                  .containsEntry("code", "access_log_too_large");
            });
  }
}
