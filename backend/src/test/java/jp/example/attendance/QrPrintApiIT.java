package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;

class QrPrintApiIT extends PostgresApiTestSupport {
  private static final String BACKGROUNDS = "/api/v1/admin/qr-print-backgrounds";
  @LocalServerPort private int port;

  @Test
  void readsBackgroundBodyWithoutHoldingADatabaseConnection(
      @Autowired WebApplicationContext context, @Autowired DataSource dataSource) throws Exception {
    var connectionHeld = new AtomicReference<Boolean>();
    var request =
        new MockHttpServletRequest(context.getServletContext(), "POST", BACKGROUNDS) {
          @Override
          public ServletInputStream getInputStream() {
            connectionHeld.set(TransactionSynchronizationManager.hasResource(dataSource));
            return super.getInputStream();
          }
        };
    request.addHeader("Authorization", "Bearer " + ADMIN);
    request.setParameter("name", "架空の背景");
    request.setContentType("image/png");
    request.setContent(image("png", 80, 60));
    var mvc =
        MockMvcBuilders.webAppContextSetup(context)
            .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
            .build();

    var response = mvc.perform(servletContext -> request).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(201);
    assertThat(connectionHeld.get()).isEqualTo(false);
  }

  @Test
  void rechecksAdministratorAfterWaitingToSaveTheInspectedImage() throws Exception {
    var png = image("png", 80, 60);
    try (var change = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      change.setAutoCommit(false);
      try (var statement =
          change.prepareStatement("DELETE FROM employee_administrators WHERE employee_id = ?")) {
        statement.setObject(1, UUID.fromString(ADMIN_ID));
        assertThat(statement.executeUpdate()).isEqualTo(1);
        var request = pool.submit(() -> upload(ADMIN, "image/png", png));
        awaitWaitingStatements(observer, "LOCK TABLE employee_administrators IN SHARE MODE%", 1);
        change.commit();
        assertProblem(request.get(8, TimeUnit.SECONDS), 403, "access_denied");
      } finally {
        change.rollback();
      }
    }
    assertThat(jdbc.sql("SELECT count(*) FROM qr_print_backgrounds").query(Long.class).single())
        .isZero();
  }

  @Test
  void validatesAndReusesBackgroundsWithoutChangingTheQr() throws Exception {
    byte[] png = image("png", 80, 60);
    var created = upload(ADMIN, "image/png", png);
    assertThat(created.statusCode()).isEqualTo(201);
    String id = body(created).path("id").stringValue();
    assertThat(upload(ADMIN, "image/jpeg", image("jpeg", 80, 60)).statusCode()).isEqualTo(201);
    assertThat(body(send(BACKGROUNDS, ADMIN, null)).size()).isEqualTo(2);
    assertThat(send(BACKGROUNDS + "/" + id, ADMIN, null).headers().firstValue("Content-Type"))
        .contains("image/png");
    assertUnauthorized(send(BACKGROUNDS, null, null));
    assertProblem(send(BACKGROUNDS, ORGANIZER, null), 403, "access_denied");
    assertProblem(send(BACKGROUNDS + "/" + id, ORGANIZER, null), 403, "access_denied");
    assertProblem(upload(ORGANIZER, "image/png", png), 403, "access_denied");
    assertProblem(upload(ADMIN, "image/png", new byte[] {1, 2}), 400, "invalid_qr_background");
    assertProblem(upload(ADMIN, "image/jpeg", png), 400, "invalid_qr_background");
    assertProblem(upload(ADMIN, "image/png", image("png", 5001, 1)), 400, "invalid_qr_background");
    assertProblem(
        upload(ADMIN, "image/png", image("png", 4100, 4000)), 400, "invalid_qr_background");
    assertProblem(
        upload(ADMIN, "image/png", new byte[5 * 1024 * 1024 + 1]), 413, "qr_background_too_large");
    String qr = issueQrToken();
    String withImage =
        DESIGN
            .strip()
            .replace(
                "}", ",\"backgroundId\":\"" + id + "\",\"backgroundZoom\":150,\"backgroundX\":70}");
    assertProblem(
        save(OFFICE, ADMIN, "0", withImage.replace(id, UUID.randomUUID().toString())),
        404,
        "qr_background_not_found");
    assertProblem(
        save(OFFICE, ADMIN, "0", withImage.replace("150", "301")), 400, "invalid_qr_print_design");
    assertThat(save(OFFICE, ADMIN, "0", withImage).statusCode()).isEqualTo(200);
    var design = body(send(OFFICE, ADMIN, null)).path("design");
    assertThat(design.path("backgroundId").stringValue()).isEqualTo(id);
    assertThat(design.path("backgroundX").intValue()).isEqualTo(70);
    assertThat(save(OFFICE, ADMIN, "1", DESIGN).statusCode()).isEqualTo(200);
    assertThat(body(send(OFFICE, ADMIN, null)).path("design").path("backgroundId").isNull())
        .isTrue();
    assertThat(body(send(BACKGROUNDS, ADMIN, null)).size()).isEqualTo(2);
    assertThat(token(send(QR_PATH, ADMIN, null))).isEqualTo(qr);
  }

  @Test
  void deletesBackgroundOnlyAfterAllReferencesIncludingHiddenDesignsAreRemoved() throws Exception {
    clock.set("2026-12-06T01:00:00Z");
    String id = registerBackground();
    String imagePath = BACKGROUNDS + "/" + id;
    String design = withBackground(id);
    var series =
        body(
            send(
                "/api/v1/admin/events",
                ADMIN,
                "{\"name\":\"架空の説明会\",\"startDate\":\"2026-12-06\"}"));
    String occurrence = OCCURRENCES + series.path("occurrences").get(0).path("id").stringValue();
    String seriesPath = SERIES + series.path("id").stringValue();
    String eventDesign = occurrence + "/qr/print-design";
    assertUnauthorized(send(imagePath, null, null, "DELETE"));
    assertProblem(send(imagePath, ORGANIZER, null, "DELETE"), 403, "access_denied");
    assertThat(save(OFFICE, ADMIN, "0", design).statusCode()).isEqualTo(200);
    assertThat(save(eventDesign, ADMIN, "0", design).statusCode()).isEqualTo(200);
    assertThat(send(occurrence + "/hide", ADMIN, null, "POST").statusCode()).isEqualTo(200);

    var rejected = send(imagePath, ADMIN, null, "DELETE");
    assertProblem(rejected, 409, "qr_background_in_use");
    var usages = body(rejected).path("usages");
    assertThat(usages.size()).isEqualTo(2);
    assertThat(usages.get(0).path("occurrenceName").isNull()).isTrue();
    assertThat(usages.get(1).path("occurrenceHidden").booleanValue()).isTrue();
    assertThat(usages.get(1).path("occurrenceName").stringValue()).isEqualTo("架空の説明会");
    assertThat(send(imagePath, ADMIN, null).statusCode()).isEqualTo(200);

    assertThat(send(seriesPath + "/hide", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    assertThat(save(OFFICE, ADMIN, "1", DESIGN).statusCode()).isEqualTo(200);
    var stillUsed = send(imagePath, ADMIN, null, "DELETE");
    assertProblem(stillUsed, 409, "qr_background_in_use");
    assertThat(body(stillUsed).path("usages").get(0).path("seriesHidden").booleanValue()).isTrue();

    assertThat(send(seriesPath + "/restore", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    assertThat(send(occurrence + "/restore", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    assertThat(save(eventDesign, ADMIN, "1", DESIGN).statusCode()).isEqualTo(200);
    String other = registerBackground();
    assertThat(send(imagePath, ADMIN, null, "DELETE").statusCode()).isEqualTo(204);
    assertProblem(send(imagePath, ADMIN, null), 404, "qr_background_not_found");
    assertThat(body(send(BACKGROUNDS, ADMIN, null)).get(0).path("id").stringValue())
        .isEqualTo(other);
    assertProblem(save(eventDesign, ADMIN, "2", design), 404, "qr_background_not_found");
  }

  @Test
  void parallelSaveAndDeletePreserveTheWinningOperationInBothOrders() throws Exception {
    verifyBackgroundRace(true);
    verifyBackgroundRace(false);
  }

  private void verifyBackgroundRace(boolean saveFirst) throws Exception {
    String id = registerBackground();
    String imagePath = BACKGROUNDS + "/" + id;
    try (var blocker = openDirectConnection();
        var observer = openDirectConnection();
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      blocker.setAutoCommit(false);
      try {
        try (var statement =
            blocker.prepareStatement(
                "SELECT id FROM qr_print_backgrounds WHERE id = ? FOR UPDATE")) {
          statement.setObject(1, UUID.fromString(id));
          statement.execute();
        }
        var first =
            pool.submit(
                () ->
                    saveFirst
                        ? save(OFFICE, ADMIN, "0", withBackground(id))
                        : send(imagePath, ADMIN, null, "DELETE"));
        awaitWaitingStatements(
            observer,
            saveFirst
                ? "%FROM qr_print_backgrounds WHERE id = % FOR KEY SHARE"
                : "%FROM qr_print_backgrounds WHERE id = % FOR UPDATE",
            1);
        var second =
            pool.submit(
                () ->
                    saveFirst
                        ? send(imagePath, ADMIN, null, "DELETE")
                        : save(OFFICE, ADMIN, "1", withBackground(id)));
        awaitWaitingStatements(
            observer,
            saveFirst
                ? "%FROM qr_print_backgrounds WHERE id = % FOR UPDATE"
                : "%FROM qr_print_backgrounds WHERE id = % FOR KEY SHARE",
            1);
        blocker.commit();
        if (saveFirst) {
          assertThat(first.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
          assertProblem(second.get(8, TimeUnit.SECONDS), 409, "qr_background_in_use");
          assertThat(
                  body(send(OFFICE, ADMIN, null)).path("design").path("backgroundId").stringValue())
              .isEqualTo(id);
        } else {
          assertThat(first.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
          assertProblem(second.get(8, TimeUnit.SECONDS), 404, "qr_background_not_found");
        }
      } finally {
        blocker.rollback();
      }
    }
  }

  private String registerBackground() throws Exception {
    var created = upload(ADMIN, "image/png", image("png", 80, 60));
    assertThat(created.statusCode()).isEqualTo(201);
    return body(created).path("id").stringValue();
  }

  private static String withBackground(String id) {
    return DESIGN.strip().replace("}", ",\"backgroundId\":\"" + id + "\"}");
  }

  private HttpResponse<String> upload(String bearer, String mime, byte[] data) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var request =
          HttpRequest.newBuilder(
                  URI.create("http://127.0.0.1:" + port + BACKGROUNDS + "?name=Demo"))
              .header("Authorization", "Bearer " + bearer)
              .header("Content-Type", mime)
              .POST(HttpRequest.BodyPublishers.ofByteArray(data))
              .build();
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }

  private static byte[] image(String format, int width, int height) throws Exception {
    var output = new ByteArrayOutputStream();
    assertThat(
            ImageIO.write(
                new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), format, output))
        .isTrue();
    return output.toByteArray();
  }

  private static final String OFFICE = QR_PATH + "/print-design";
  private static final String OCCURRENCES = "/api/v1/admin/event-occurrences/";
  private static final String SERIES = "/api/v1/admin/event-series/";
  private static final String DESIGN =
      """
      {"width":1000,"height":1000,"headline":"受付のご案内","guidance":"カメラで読み取ってください。","qrX":65,"qrY":45,"qrPercent":35}
      """;

  @Test
  void officeDesignIsAdminOnlyAndNeverChangesIssuance() throws Exception {
    assertUnauthorized(send(OFFICE, null, null));
    assertUnauthorized(save(OFFICE, null, "0", DESIGN));
    for (String bearer : List.of(MANAGER, ORGANIZER, EMPLOYEE_A)) {
      assertProblem(send(OFFICE, bearer, null), 403, "access_denied");
      assertProblem(save(OFFICE, bearer, "0", DESIGN), 403, "access_denied");
    }
    var empty = body(send(OFFICE, ADMIN, null));
    assertThat(empty.path("revision").stringValue()).isEqualTo("0");
    assertThat(empty.path("design").path("width").intValue()).isEqualTo(2480);
    assertThat(empty.path("limits").path("minQrPercent").intValue()).isEqualTo(30);
    assertThat(designCount()).isZero();

    var saved = save(OFFICE, ADMIN, "0", DESIGN);
    assertThat(saved.statusCode()).isEqualTo(200);
    assertThat(body(saved).path("revision").stringValue()).isEqualTo("1");
    assertThat(body(send(OFFICE, SCOPED_ADMIN, null))).isEqualTo(body(saved));
    assertThat(body(send(QR_PATH, ADMIN, null)).path("current").isNull()).isTrue();
    assertThat(officeAuditCount()).isZero();

    String original = issueQrToken();
    assertProblem(save(OFFICE, SCOPED_ADMIN, "0", DESIGN), 409, "qr_print_design_changed");
    var second = save(OFFICE, SCOPED_ADMIN, "1", DESIGN.replace("受付のご案内", "出社のご案内"));
    assertThat(second.statusCode()).isEqualTo(200);
    assertThat(body(second).path("revision").stringValue()).isEqualTo("2");
    assertThat(designCount()).isEqualTo(1);
    assertThat(officeAuditCount()).isEqualTo(1);
    assertThat(token(send(QR_PATH, ADMIN, null))).isEqualTo(original);
    assertThat(send(BASE, EMPLOYEE_A, qrBody(original)).statusCode()).isEqualTo(201);
    var rotated = send(QR_PATH + "/rotate", ADMIN, "{\"expectedRevision\":\"1\"}");
    assertThat(rotated.statusCode()).isEqualTo(200);
    assertThat(token(rotated)).isNotEqualTo(original);
    assertThat(body(send(OFFICE, ADMIN, null))).isEqualTo(body(second));
    assertThat(second.body()).doesNotContain("qrToken", "nonce", token(rotated), original);
  }

  @Test
  void rejectsInvalidPaperTextAndPlacementWithoutOverwritingSavedDesign() throws Exception {
    var saved = save(OFFICE, ADMIN, "0", DESIGN);
    assertThat(saved.statusCode()).isEqualTo(200);
    for (String invalid :
        List.of(
            DESIGN.replace("\"width\":1000", "\"width\":299"),
            DESIGN.replace("1000", "5000"),
            DESIGN.replace("\"width\":1000", "\"width\":1000.5"),
            DESIGN.replace("\"qrX\":65", "\"qrX\":66"),
            DESIGN.replace("\"qrY\":45", "\"qrY\":19"),
            DESIGN.replace("\"qrY\":45", "\"qrY\":46"),
            DESIGN.replace("\"qrPercent\":35", "\"qrPercent\":29"),
            DESIGN.replace("1000", "600"),
            DESIGN.replace("受付のご案内", "文".repeat(61)),
            DESIGN.replace("カメラで読み取ってください。", "文".repeat(121)),
            DESIGN.replace("受付のご案内", "改行\\n見出し"))) {
      assertProblem(save(OFFICE, ADMIN, "1", invalid), 400, "invalid_qr_print_design");
    }
    assertThat(body(send(OFFICE, ADMIN, null))).isEqualTo(body(saved));
  }

  @Test
  void occurrenceDesignsAreSeparateAndHiddenEventsCannotLoadOrSave() throws Exception {
    clock.set("2026-12-06T01:00:00Z");
    var created =
        send("/api/v1/admin/events", ADMIN, "{\"name\":\"架空の説明会\",\"startDate\":\"2026-12-06\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    var event = body(created);
    String id = event.path("occurrences").get(0).path("id").stringValue();
    String series = SERIES + event.path("id").stringValue();
    String other =
        body(send(series + "/events", ADMIN, "{\"name\":\"別の回\",\"startDate\":\"2026-12-06\"}"))
            .path("id")
            .stringValue();
    String qr = OCCURRENCES + id + "/qr";
    String path = qr + "/print-design";
    assertProblem(send(path, ORGANIZER, null), 403, "access_denied");
    assertProblem(save(path, MANAGER, "0", DESIGN), 403, "access_denied");
    assertProblem(
        send(OCCURRENCES + UUID.randomUUID() + "/qr/print-design", ADMIN, null),
        404,
        "event_occurrence_not_found");
    var saved = save(path, ADMIN, "0", DESIGN.replace("受付のご案内", "説明会の受付"));
    assertThat(saved.statusCode()).isEqualTo(200);
    assertThat(body(send(OFFICE, ADMIN, null)).path("revision").stringValue()).isEqualTo("0");
    assertThat(
            body(send(OCCURRENCES + other + "/qr/print-design", ADMIN, null))
                .path("revision")
                .stringValue())
        .isEqualTo("0");
    var issued = send(qr, ADMIN, null, "POST");
    assertThat(issued.statusCode()).isEqualTo(201);
    String old = token(issued);
    assertThat(
            send(
                    "/api/v1/me/event-attendances",
                    EMPLOYEE_A,
                    "{\"occurrenceId\":\"" + id + "\",\"qrToken\":\"" + old + "\"}")
                .statusCode())
        .isEqualTo(201);
    assertThat(body(send(path, ADMIN, null))).isEqualTo(body(saved));
    assertThat(token(send(qr, ADMIN, null))).isEqualTo(old);
    assertThat(body(send(qr + "/audit", ADMIN, null)).path("entries").size()).isEqualTo(1);

    assertThat(send(OCCURRENCES + id + "/hide", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    assertProblem(send(path, ADMIN, null), 409, "event_occurrence_hidden");
    assertThat(send(OCCURRENCES + id + "/restore", ADMIN, null, "POST").statusCode())
        .isEqualTo(200);
    assertThat(send(series + "/hide", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    assertProblem(send(path, ADMIN, null), 409, "event_series_hidden");
    assertProblem(save(path, ADMIN, "1", DESIGN), 409, "event_series_hidden");
    assertThat(send(series + "/restore", ADMIN, null, "POST").statusCode()).isEqualTo(200);
    assertThat(body(send(path, ADMIN, null))).isEqualTo(body(saved));
    assertThat(body(send(qr, ADMIN, null)).path("current").isNull()).isTrue();
  }

  @Test
  void eventDesignSaveUsesTheCurrentTokyoPeriodAndRejectsAStaleEditorAfterEnd() throws Exception {
    clock.set("2026-12-07T14:59:59Z");
    var created =
        send(
            "/api/v1/admin/events",
            ADMIN,
            "{\"name\":\"架空の境界確認\",\"startDate\":\"2026-12-08\",\"endDate\":\"2026-12-08\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    String id = body(created).path("occurrences").get(0).path("id").stringValue();
    String path = OCCURRENCES + id + "/qr/print-design";

    var upcoming = save(path, ADMIN, "0", DESIGN.replace("受付のご案内", "開催前の案内"));
    assertThat(upcoming.statusCode()).isEqualTo(200);
    assertThat(body(upcoming).path("revision").stringValue()).isEqualTo("1");

    clock.set("2026-12-07T15:00:00Z");
    var inProgress = save(path, ADMIN, "1", DESIGN.replace("受付のご案内", "開催中の案内"));
    assertThat(inProgress.statusCode()).isEqualTo(200);
    assertThat(body(inProgress).path("revision").stringValue()).isEqualTo("2");

    clock.set("2026-12-08T14:59:59Z");
    var endDate = save(path, ADMIN, "2", DESIGN.replace("受付のご案内", "終了日当日の案内"));
    assertThat(endDate.statusCode()).isEqualTo(200);
    assertThat(body(endDate).path("revision").stringValue()).isEqualTo("3");

    var staleEditor = body(send(path, ADMIN, null));
    assertThat(staleEditor.path("revision").stringValue()).isEqualTo("3");
    clock.set("2026-12-08T15:00:00Z");
    assertProblem(
        save(path, ADMIN, "3", DESIGN.replace("受付のご案内", "終了後の変更")), 409, "event_occurrence_ended");
    assertThat(body(send(path, ADMIN, null))).isEqualTo(staleEditor);
  }

  private HttpResponse<String> save(String path, String bearer, String revision, String design)
      throws Exception {
    return send(
        path,
        bearer,
        "{\"expectedRevision\":\"" + revision + "\",\"design\":" + design + "}",
        "PUT");
  }

  private long designCount() {
    return jdbc.sql("SELECT count(*) FROM qr_print_designs").query(Long.class).single();
  }

  private long officeAuditCount() {
    return jdbc.sql("SELECT count(*) FROM attendance_qr_audit").query(Long.class).single();
  }

  private static String token(HttpResponse<String> response) {
    return body(response).path("current").path("token").stringValue();
  }
}
