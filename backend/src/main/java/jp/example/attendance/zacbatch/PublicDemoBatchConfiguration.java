package jp.example.attendance.zacbatch;

import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.json.JsonMapper;

/** Wires the reusable batch logic only to the local, in-process fictional receiver. */
@Configuration(proxyBeanMethods = false)
@Profile("public-demo")
class PublicDemoBatchConfiguration {
  @Bean
  ZacAttendanceClient publicDemoZacAttendanceClient(PublicDemoZacMockServer mock, JsonMapper json) {
    var httpClient =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(new DirectConnectionOnly())
            .build();
    return new ZacAttendanceClient(mock.baseUrl(), httpClient, json);
  }

  private static final class DirectConnectionOnly extends ProxySelector {
    @Override
    public List<Proxy> select(URI uri) {
      return List.of(Proxy.NO_PROXY);
    }

    @Override
    public void connectFailed(URI uri, SocketAddress address, java.io.IOException exception) {
      // An unreachable local receiver is treated as an uncertain result by the batch service.
    }
  }
}
