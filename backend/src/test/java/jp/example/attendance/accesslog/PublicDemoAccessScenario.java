package jp.example.attendance.accesslog;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.identity.IdentityProvider.Identity;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletRequest;

/** Runs the browser sample through the actual controllers on the test's isolated schema. */
public final class PublicDemoAccessScenario {
  private static final Identity ADMIN =
      new Identity(UUID.fromString("00000000-0000-4000-8000-000000000005"), true);
  private static final Identity QUALITY_VIEWER =
      new Identity(UUID.fromString("00000000-0000-4000-8000-000000000006"), true);

  private PublicDemoAccessScenario() {}

  public static void verify(Connection connection, boolean legacy) {
    var source = new SingleConnectionDataSource(connection, true);
    var template = new JdbcTemplate(source);
    var client = JdbcClient.create(template);
    // Use the same administrator check as the application on this exact schema.
    var beans = new DefaultListableBeanFactory();
    beans.registerSingleton("jdbc", client);
    beans.registerSingleton("template", template);
    var service =
        new AccessLogService(
            new AccessLogCsvParser(new DemoAccessCardResolver()),
            new AccessLogRepository(client, template),
            beans.createBean(AdministratorAccess.class),
            new DataSourceTransactionManager(source));
    var examples = new PublicDemoAccessCsvController(service, client);
    var response = examples.download(ADMIN);
    assertThat(response.getStatusCode().value()).isEqualTo(legacy ? 404 : 200);
    if (legacy) return;

    String day =
        client
            .sql(
                "SELECT entry_date FROM access_log_entries WHERE employee_id = '00000000-0000-4000-8000-000000000015' ORDER BY entry_date DESC LIMIT 1")
            .query(LocalDate.class)
            .single()
            .toString();
    var logs = new AccessLogController(service);
    assertComparison(logs, day, LocalTime.of(9, 0, 30));
    var input = new MockHttpServletRequest("POST", "/api/v1/admin/access-log-imports");
    input.setContentType("text/csv");
    input.setContent(response.getBody());
    var imported = logs.upload(ADMIN, input);
    assertThat(imported.sourceRowCount()).isEqualTo(7);
    assertThat(imported.unresolvedCardCount()).isZero();
    assertThat(examples.download(ADMIN).getBody()).isEqualTo(response.getBody());
    assertThat(logs.history(ADMIN))
        .filteredOn(
            row ->
                row.status().equals("active") && row.periodStart().equals(imported.periodStart()))
        .extracting(AccessLogModels.ImportSummary::id)
        .containsExactly(imported.id());
    assertComparison(logs, day, LocalTime.of(9, 2));
  }

  private static void assertComparison(AccessLogController logs, String day, LocalTime firstEntry) {
    var result = logs.reconcile(QUALITY_VIEWER, day, day);
    var qualityA = UUID.fromString("00000000-0000-4000-8000-000000000015");
    assertThat(result.rows())
        .filteredOn(row -> row.employeeId().equals(qualityA))
        .extracting(row -> row.firstEntryAt().atZone(ZoneId.of("Asia/Tokyo")).toLocalTime())
        .containsExactly(firstEntry);
    assertThat(result.rows())
        .extracting(AccessLogModels.ReconciliationRow::status)
        .as("quality attendance on %s", day)
        .contains(
            "consistent",
            "check_in_without_entry",
            "entry_without_check_in",
            "check_in_before_entry");
    assertThat(result.rows())
        .extracting(AccessLogModels.ReconciliationRow::employeeId)
        .doesNotHaveDuplicates();
  }
}
