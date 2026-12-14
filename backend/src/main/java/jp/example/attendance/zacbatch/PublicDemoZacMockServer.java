package jp.example.attendance.zacbatch;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Loopback-only, in-process fictional receiver for the browser demo batch. */
@Component
@Profile("public-demo")
final class PublicDemoZacMockServer implements AutoCloseable {
  private static final int MAX_REQUEST_BYTES = 1_048_576;
  private static final String CONTRACT = "attendance-sync-demo/v1";
  private final HttpServer server;
  private final JsonMapper json;

  PublicDemoZacMockServer(JsonMapper json) throws IOException {
    this.json = json;
    server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
    server.createContext("/mock/attendance-batches", this::receive);
    server.start();
  }

  String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
  }

  private void receive(HttpExchange exchange) throws IOException {
    if (!exchange.getRequestMethod().equals("POST")) {
      reply(exchange, 405, Map.of("code", "method_not_allowed"));
      return;
    }
    byte[] request = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
    if (request.length > MAX_REQUEST_BYTES) {
      reply(exchange, 413, Map.of("code", "request_too_large"));
      return;
    }
    JsonNode root;
    try {
      root = json.readTree(request);
    } catch (JacksonException invalid) {
      reply(exchange, 400, Map.of("code", "invalid_demo_request"));
      return;
    }
    JsonNode entries = root == null ? null : root.get("entries");
    if (root == null
        || !root.isObject()
        || !CONTRACT.equals(root.path("contract").asString(null))
        || !"FICTIONAL_OFFICE_CHECK_INS".equals(root.path("batchKind").asString(null))
        || entries == null
        || !entries.isArray()
        || entries.size() > 500) {
      reply(exchange, 400, Map.of("code", "invalid_demo_request"));
      return;
    }

    List<Map<String, Object>> results = new ArrayList<>();
    int index = 0;
    for (JsonNode entry : entries) {
      String employeeCode = entry.path("employeeCode").asString(null);
      String checkedAt = entry.path("checkedAtJst").asString(null);
      String kind = entry.path("entryKind").asString(null);
      if (employeeCode == null
          || !employeeCode.matches("DEMO-[0-9]{3}")
          || checkedAt == null
          || !checkedAt.endsWith("+09:00")
          || !"OFFICE_CHECK_IN".equals(kind)) {
        reply(exchange, 400, Map.of("code", "invalid_demo_request"));
        return;
      }
      var result = new LinkedHashMap<String, Object>();
      result.put("index", index++);
      result.put("employeeCode", employeeCode);
      result.put("outcome", "accepted");
      results.add(result);
    }

    reply(
        exchange,
        200,
        Map.of(
            "contract",
            CONTRACT,
            "recordCount",
            results.size(),
            "acceptedCount",
            results.size(),
            "alreadyPresentCount",
            0,
            "rejectedCount",
            0,
            "entries",
            results));
  }

  private void reply(HttpExchange exchange, int status, Object value) throws IOException {
    byte[] response = json.writeValueAsBytes(value);
    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    exchange.getResponseHeaders().set("Cache-Control", "no-store");
    exchange.sendResponseHeaders(status, response.length);
    try (var output = exchange.getResponseBody()) {
      output.write(response);
    }
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
