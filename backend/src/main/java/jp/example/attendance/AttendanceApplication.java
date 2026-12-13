package jp.example.attendance;

import java.time.Clock;
import java.util.Arrays;
import jp.example.attendance.zacbatch.ZacAttendanceBatchResult;
import jp.example.attendance.zacbatch.ZacAttendanceBatchService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class AttendanceApplication {
  public static void main(String[] args) {
    boolean runZacBatchOnce =
        Arrays.stream(args).anyMatch("--attendance.zac-batch.run-once=true"::equals);
    SpringApplication application = new SpringApplication(AttendanceApplication.class);
    if (!runZacBatchOnce) {
      application.run(args);
      return;
    }
    validateOneShotInputs(args);
    application.setWebApplicationType(WebApplicationType.NONE);
    try (ConfigurableApplicationContext context = application.run(args)) {
      runZacBatchOnce(context);
    }
  }

  @Bean
  Clock attendanceClock() {
    return Clock.systemUTC();
  }

  private static void validateOneShotInputs(String[] args) {
    long profileArgumentCount =
        Arrays.stream(args)
            .filter(argument -> argument.startsWith("--spring.profiles.active"))
            .count();
    long configArgumentCount =
        Arrays.stream(args)
            .filter(argument -> argument.startsWith("--spring.config.location"))
            .count();
    boolean localProfiles =
        profileArgumentCount == 1
            && Arrays.stream(args).anyMatch("--spring.profiles.active=dev,zac-mock"::equals);
    boolean packagedConfiguration =
        configArgumentCount == 1
            && Arrays.stream(args).anyMatch("--spring.config.location=classpath:/"::equals);
    boolean localMockEndpoint =
        Arrays.stream(args)
            .filter(argument -> argument.startsWith("--attendance.zac-mock.base-url="))
            .anyMatch(
                argument ->
                    argument.matches(
                        "--attendance\\.zac-mock\\.base-url=http://127\\.0\\.0\\.1:[0-9]+/?"));
    String databaseUrl = System.getenv().getOrDefault("ATTENDANCE_DB_URL", "");
    boolean datasourceOverride =
        System.getenv("SPRING_DATASOURCE_URL") != null
            || System.getenv("SPRING_DATASOURCE_USERNAME") != null
            || System.getenv("SPRING_DATASOURCE_PASSWORD") != null
            || System.getenv("SPRING_APPLICATION_JSON") != null
            || System.getenv("SPRING_CONFIG_ADDITIONAL_LOCATION") != null
            || System.getenv("ATTENDANCE_ZAC_MOCK_BASE_URL") != null
            || System.getProperty("spring.datasource.url") != null
            || System.getProperty("spring.datasource.username") != null
            || System.getProperty("spring.datasource.password") != null
            || System.getProperty("spring.config.location") != null
            || System.getProperty("spring.config.additional-location") != null
            || Arrays.stream(args)
                .anyMatch(
                    argument ->
                        argument.startsWith("--spring.datasource.")
                            || argument.startsWith("--spring.config.additional-location"));

    if (!localProfiles || !packagedConfiguration || !localMockEndpoint) {
      throw new IllegalStateException(
          "A one-shot batch requires the packaged dev profile and a loopback zac-mock endpoint.");
    }
    if (!databaseUrl.matches(
            "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/attendance_preview_[0-9a-f]{24}")
        || !"attendance_preview".equals(System.getenv("ATTENDANCE_DB_USER"))
        || System.getenv().getOrDefault("ATTENDANCE_DB_PASSWORD", "").isBlank()
        || datasourceOverride) {
      throw new IllegalStateException(
          "A one-shot batch may use only the disposable local attendance preview database.");
    }
  }

  private static void runZacBatchOnce(ConfigurableApplicationContext context) {
    Environment environment = context.getEnvironment();
    var profiles = Arrays.asList(environment.getActiveProfiles());
    if (!profiles.contains("dev") || !profiles.contains("zac-mock")) {
      throw new IllegalStateException(
          "A one-shot batch requires both the dev and zac-mock profiles.");
    }
    String databaseUrl = environment.getProperty("spring.datasource.url", "");
    if (!databaseUrl.matches(
        "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/attendance_preview_[0-9a-f]{24}")) {
      throw new IllegalStateException(
          "A one-shot batch may use only the disposable local attendance preview database.");
    }

    ZacAttendanceBatchResult result = context.getBean(ZacAttendanceBatchService.class).runOnce();
    System.out.printf(
        "ZAC_BATCH_DEMO_RESULT runId=%s outcome=%s waitingForMemberCode=%d selected=%d "
            + "submitted=%d succeeded=%d alreadyRecorded=%d retryableFailures=%d "
            + "retryExhausted=%d outcomeUnknown=%d notSubmitted=%d%n",
        result.runId(),
        result.outcome(),
        result.waitingForMemberCode(),
        result.selected(),
        result.submitted(),
        result.succeeded(),
        result.alreadyRecorded(),
        result.retryableFailures(),
        result.retryExhausted(),
        result.outcomeUnknown(),
        result.notSubmitted());
  }
}
