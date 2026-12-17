package jp.example.attendance.demo;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("public-demo")
class PublicDemoDataSourceConfiguration {
  @Bean(name = "physicalDataSource", destroyMethod = "close")
  @ConfigurationProperties("spring.datasource.hikari")
  HikariDataSource physicalDataSource(
      @Value("${spring.datasource.url}") String url,
      @Value("${spring.datasource.username}") String username,
      @Value("${spring.datasource.password}") String password) {
    var dataSource = new HikariDataSource();
    dataSource.setJdbcUrl(url);
    dataSource.setUsername(username);
    dataSource.setPassword(password);
    dataSource.setSchema(WorkspaceSchemaDataSource.DEFAULT_SCHEMA);
    return dataSource;
  }

  @Bean
  @Primary
  DataSource demoWorkspaceDataSource(@Qualifier("physicalDataSource") HikariDataSource physical) {
    return new WorkspaceSchemaDataSource(physical);
  }
}
