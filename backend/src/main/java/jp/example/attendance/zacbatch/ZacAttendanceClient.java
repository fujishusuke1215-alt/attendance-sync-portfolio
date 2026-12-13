package jp.example.attendance.zacbatch;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** HTTP client for a loopback-only mock. It is not a production ZAC adapter. */
class ZacAttendanceClient {
  private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
  private static final DateTimeFormatter DEMO_TIMESTAMP = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
  private static final String DEMO_CONTRACT = "attendance-sync-demo/v1";
  private static final String DEMO_BATCH_KIND = "FICTIONAL_OFFICE_CHECK_INS";
  private static final String DEMO_ENTRY_KIND = "OFFICE_CHECK_IN";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(8);

  private final URI batchUri;
  private final HttpClient httpClient;
  private final JsonMapper json;

  ZacAttendanceClient(String baseUrl, HttpClient httpClient, JsonMapper json) {
    this.batchUri = requireLoopbackBaseUrl(baseUrl).resolve("mock/attendance-batches");
    this.httpClient = httpClient;
    this.json = json;
  }

  static URI requireLoopbackBaseUrl(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalStateException(
          "The zac-mock profile requires attendance.zac-mock.base-url.");
    }
    final URI uri;
    try {
      uri = URI.create(value.trim());
    } catch (IllegalArgumentException exception) {
      throw new IllegalStateException("The local mock URL is invalid.", exception);
    }
    if (!"http".equals(uri.getScheme())
        || !"127.0.0.1".equals(uri.getHost())
        || uri.getPort() < 1
        || uri.getRawUserInfo() != null
        || (uri.getPath() != null && !uri.getPath().isEmpty() && !uri.getPath().equals("/"))
        || uri.getQuery() != null
        || uri.getFragment() != null) {
      throw new IllegalStateException(
          "The zac-mock endpoint must be an HTTP URL on 127.0.0.1 with an explicit port.");
    }
    return URI.create("http://127.0.0.1:" + uri.getPort() + "/");
  }

  MockResponse importAttendances(List<SelectedAttendance> selected) {
    if (selected.isEmpty()) return MockResponse.received(List.of());
    final String requestBody;
    try {
      requestBody = json.writeValueAsString(requestBody(selected));
    } catch (JacksonException exception) {
      return MockResponse.unknown("response_unrecognized");
    }

    var request =
        HttpRequest.newBuilder(batchUri)
            .timeout(REQUEST_TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();
    try {
      HttpResponse<byte[]> response =
          httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        return MockResponse.unknown("transport_ambiguous");
      }
      if (response.body().length > 1_048_576) {
        return MockResponse.unknown("response_unrecognized");
      }
      return parseResponse(response.body(), selected);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      return MockResponse.unknown("transport_ambiguous");
    } catch (IOException | RuntimeException exception) {
      // A failed read does not establish whether the mock accepted the request.
      return MockResponse.unknown("transport_ambiguous");
    }
  }

  private static Map<String, Object> requestBody(List<SelectedAttendance> selected) {
    List<Map<String, String>> entries = new ArrayList<>();
    for (SelectedAttendance attendance : selected) {
      var entry = new LinkedHashMap<String, String>();
      entry.put("employeeCode", attendance.memberCode());
      entry.put(
          "checkedAtJst",
          DEMO_TIMESTAMP.format(OffsetDateTime.ofInstant(attendance.checkedAt(), TOKYO)));
      entry.put("entryKind", DEMO_ENTRY_KIND);
      entries.add(entry);
    }
    var body = new LinkedHashMap<String, Object>();
    body.put("contract", DEMO_CONTRACT);
    body.put("batchKind", DEMO_BATCH_KIND);
    body.put("entries", entries);
    return body;
  }

  private MockResponse parseResponse(byte[] body, List<SelectedAttendance> selected) {
    final JsonNode root;
    try {
      root = json.readTree(body);
    } catch (JacksonException exception) {
      return MockResponse.unknown("response_unrecognized");
    }
    if (root == null || !root.isObject()) return MockResponse.unknown("response_unrecognized");

    int recordCount = nonNegativeInt(root.get("recordCount"));
    int acceptedCount = nonNegativeInt(root.get("acceptedCount"));
    int alreadyPresentCount = nonNegativeInt(root.get("alreadyPresentCount"));
    int rejectedCount = nonNegativeInt(root.get("rejectedCount"));
    JsonNode rowsNode = root.get("entries");
    if (!DEMO_CONTRACT.equals(root.path("contract").asString(null))
        || recordCount != selected.size()
        || acceptedCount < 0
        || alreadyPresentCount < 0
        || rejectedCount < 0
        || acceptedCount + alreadyPresentCount + rejectedCount != recordCount
        || rowsNode == null
        || !rowsNode.isArray()
        || rowsNode.size() != selected.size()) {
      return MockResponse.unknown("response_unrecognized");
    }

    var aligned = new ArrayList<JsonNode>(java.util.Collections.nCopies(selected.size(), null));
    for (JsonNode row : rowsNode) {
      if (row == null || !row.isObject()) return MockResponse.unknown("response_unrecognized");
      int index = nonNegativeInt(row.get("index"));
      if (index < 0 || index >= selected.size() || aligned.set(index, row) != null) {
        return MockResponse.unknown("response_unrecognized");
      }
    }

    var results = new ArrayList<RowDisposition>();
    int parsedAccepted = 0;
    int parsedAlreadyPresent = 0;
    int parsedRejected = 0;
    for (int index = 0; index < aligned.size(); index++) {
      JsonNode row = aligned.get(index);
      if (row == null || !row.isObject()) return MockResponse.unknown("response_unrecognized");
      String memberCode = row.path("employeeCode").asString(null);
      if (!selected.get(index).memberCode().equals(memberCode)) {
        return MockResponse.unknown("response_unrecognized");
      }
      String outcome = row.path("outcome").asString(null);
      switch (outcome == null ? "" : outcome) {
        case "accepted" -> {
          parsedAccepted++;
          results.add(RowDisposition.SUCCEEDED);
        }
        case "already_present" -> {
          parsedAlreadyPresent++;
          results.add(RowDisposition.ALREADY_RECORDED);
        }
        case "rejected" -> {
          parsedRejected++;
          results.add(RowDisposition.RETRYABLE_FAILURE);
        }
        default -> {
          return MockResponse.unknown("response_unrecognized");
        }
      }
    }
    if (parsedAccepted != acceptedCount
        || parsedAlreadyPresent != alreadyPresentCount
        || parsedRejected != rejectedCount) {
      return MockResponse.unknown("response_unrecognized");
    }
    return MockResponse.received(results);
  }

  private static int nonNegativeInt(JsonNode node) {
    if (node == null || !node.isIntegralNumber()) return -1;
    int value = node.asInt(-1);
    return value < 0 ? -1 : value;
  }

  record SelectedAttendance(
      java.util.UUID employeeId,
      java.time.LocalDate attendanceDate,
      Instant checkedAt,
      String memberCode,
      int previousAttempts) {}

  enum RowDisposition {
    SUCCEEDED,
    ALREADY_RECORDED,
    RETRYABLE_FAILURE
  }

  record MockResponse(List<RowDisposition> results, String unknownCategory) {
    MockResponse {
      results = List.copyOf(results);
    }

    static MockResponse received(List<RowDisposition> results) {
      return new MockResponse(results, null);
    }

    static MockResponse unknown(String category) {
      return new MockResponse(List.of(), category);
    }

    boolean isUnknown() {
      return unknownCategory != null;
    }
  }
}
