package jp.example.attendance;

import java.util.Arrays;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration(proxyBeanMethods = false)
@Profile("!public-demo")
class DevelopmentMode {
  @Bean
  static BeanFactoryPostProcessor requireDevelopmentMode(Environment environment) {
    return factory -> {
      if (!Arrays.asList(environment.getActiveProfiles()).contains("dev")
          || environment.acceptsProfiles(Profiles.of("prod | production"))) {
        throw new IllegalStateException("This application requires the explicit dev profile.");
      }
      if (!"127.0.0.1".equals(environment.getProperty("server.address"))) {
        throw new IllegalStateException("Development mode requires server.address=127.0.0.1.");
      }
    };
  }
}
