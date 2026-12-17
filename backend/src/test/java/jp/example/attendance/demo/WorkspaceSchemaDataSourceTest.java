package jp.example.attendance.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

class WorkspaceSchemaDataSourceTest {
  private final PublicDemoDataSourceConfiguration configuration =
      new PublicDemoDataSourceConfiguration();

  @Test
  void rejectsTransactionPoolingBeforeOpeningConnectionsWithoutEchoingTheUrl() {
    for (String host :
        new String[] {
          "ep-example-pooler.example.invalid",
          "ep-standby.example.invalid:5432,EP-SAMPLE-POOLER.example.invalid:5432"
        }) {
      try (var pool = configured("jdbc:postgresql://" + host + "/demo?sslmode=require")) {
        assertThatIllegalStateException()
            .isThrownBy(() -> configuration.demoWorkspaceDataSource(pool))
            .withMessageContaining("direct PostgreSQL")
            .withMessageNotContaining("example")
            .withMessageNotContaining("jdbc:")
            .withMessageNotContaining("sslmode");
        assertThat(pool.isRunning()).isFalse();
      }
    }
  }

  @Test
  void acceptsDirectConnectionsEvenIfTheDatabaseOrOptionsContainPoolerText() {
    try (var pool =
        configured(
            "jdbc:postgresql://ep-example.example.invalid:5432/ep-sample-pooler.db"
                + "?ApplicationName=app,ep-demo-pooler.example.invalid")) {
      assertThat(configuration.demoWorkspaceDataSource(pool))
          .isInstanceOf(WorkspaceSchemaDataSource.class);
      assertThat(pool.isRunning()).isFalse();
    }
  }

  private HikariDataSource configured(String url) {
    return configuration.physicalDataSource(url, "demo", "");
  }
}
