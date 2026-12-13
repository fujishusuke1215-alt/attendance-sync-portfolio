package jp.example.attendance.zacbatch;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ZacAttendanceClientTest {
  @Test
  void requiresAnExplicitLoopbackMockEndpoint() {
    assertThatThrownBy(
            () ->
                new ZacAttendanceClient(
                    "", HttpClient.newHttpClient(), JsonMapper.builder().build()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("requires attendance.zac-mock.base-url");
    assertThatThrownBy(
            () ->
                new ZacAttendanceClient(
                    "http://example.invalid:8080",
                    HttpClient.newHttpClient(),
                    JsonMapper.builder().build()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("127.0.0.1");
  }
}
