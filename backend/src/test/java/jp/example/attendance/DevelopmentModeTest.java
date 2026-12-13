package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DevelopmentModeTest {
  private final ApplicationContextRunner context =
      new ApplicationContextRunner().withUserConfiguration(DevelopmentMode.class);

  @Test
  void requiresAnExplicitlyActiveDevelopmentProfile() {
    context
        .withPropertyValues("server.address=127.0.0.1", "spring.profiles.default=dev")
        .run(application -> assertThat(application).hasFailed());
  }

  @Test
  void rejectsMixingDevelopmentAndProduction() {
    context
        .withInitializer(
            application -> application.getEnvironment().setActiveProfiles("dev", "production"))
        .withPropertyValues("server.address=127.0.0.1")
        .run(application -> assertThat(application).hasFailed());
  }

  @Test
  void rejectsBindingToNonLoopback() {
    context
        .withInitializer(application -> application.getEnvironment().setActiveProfiles("dev"))
        .withPropertyValues("server.address=0.0.0.0")
        .run(application -> assertThat(application).hasFailed());
  }

  @Test
  void allowsExplicitDevelopmentOnLoopback() {
    context
        .withInitializer(application -> application.getEnvironment().setActiveProfiles("dev"))
        .withPropertyValues("server.address=127.0.0.1")
        .run(application -> assertThat(application).hasNotFailed());
  }
}
