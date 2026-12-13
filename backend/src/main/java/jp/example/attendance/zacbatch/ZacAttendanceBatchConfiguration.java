package jp.example.attendance.zacbatch;

import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.json.JsonMapper;

/** The batch client exists only when a developer explicitly enables the local mock profile. */
@Configuration
@Profile("dev & zac-mock")
class ZacAttendanceBatchConfiguration {
  @Bean
  ZacAttendanceClient zacAttendanceClient(
      @Value("${attendance.zac-mock.base-url:}") String baseUrl) {
    var httpClient =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(new DirectConnectionOnly())
            .build();
    return new ZacAttendanceClient(baseUrl, httpClient, JsonMapper.builder().build());
  }

  private static final class DirectConnectionOnly extends ProxySelector {
    @Override
    public List<Proxy> select(URI uri) {
      return List.of(Proxy.NO_PROXY);
    }

    @Override
    public void connectFailed(URI uri, SocketAddress address, java.io.IOException exception) {
      // The batch client records the outcome as uncertain without logging request details.
    }
  }
}
