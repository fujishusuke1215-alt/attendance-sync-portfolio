package jp.example.attendance.identity;

import jakarta.servlet.DispatcherType;
import jp.example.attendance.web.ApiProblems;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SecurityConfiguration {
  @Bean
  SecurityFilterChain apiSecurity(HttpSecurity http, IdentityProvider identities, JsonMapper json)
      throws Exception {
    return http
        // This API authenticates each request via its Authorization header.
        .csrf(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .sessionManagement(
            sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            requests ->
                requests
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/health", "/health/ready")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/",
                        "/index.html",
                        "/assets/**",
                        "/qr-check-in",
                        "/qr-event",
                        "/demo-start.png",
                        "/demo/start")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/demo/session")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/demo/session")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/demo/experience/office-check-in")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/admin/demo/attendance-batch")
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, "/api/v1/admin/demo/access-log-csv")
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, "/api/v1/admin/demo/attendance-batch")
                    .authenticated()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/me",
                        "/api/v1/team-attendance",
                        "/api/v1/access-log-reconciliation",
                        "/api/v1/event-attendance/series",
                        "/api/v1/event-attendance/series/{seriesId}/export",
                        "/api/v1/event-attendance/occurrences/{occurrenceId}",
                        "/api/v1/event-attendance/occurrences/{occurrenceId}/export")
                    .authenticated()
                    // Check the live administrator assignment in the service and audit any denial
                    // there.
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/admin/permissions",
                        "/api/v1/admin/permission-audit",
                        "/api/v1/admin/attendance-qr",
                        "/api/v1/admin/attendance-qr/audit",
                        "/api/v1/admin/attendance-qr/print-design",
                        "/api/v1/admin/qr-print-backgrounds",
                        "/api/v1/admin/qr-print-backgrounds/{id}",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/qr",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/qr/print-design",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/qr/audit",
                        "/api/v1/admin/event-occurrences/hidden",
                        "/api/v1/admin/event-series/hidden",
                        "/api/v1/admin/access-log-imports",
                        "/api/v1/admin/events")
                    .authenticated()
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/v1/admin/qr-print-backgrounds",
                        "/api/v1/admin/access-log-imports",
                        "/api/v1/admin/attendance-qr",
                        "/api/v1/admin/attendance-qr/rotate",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/qr",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/qr/rotate",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/hide",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/restore",
                        "/api/v1/admin/event-series/{seriesId}/hide",
                        "/api/v1/admin/event-series/{seriesId}/restore",
                        "/api/v1/admin/organization-sync",
                        "/api/v1/admin/demo/past-check-in",
                        "/api/v1/admin/events",
                        "/api/v1/admin/event-series/{seriesId}/events")
                    .authenticated()
                    .requestMatchers(
                        HttpMethod.PUT,
                        "/api/v1/admin/attendance-qr/print-design",
                        "/api/v1/admin/event-occurrences/{occurrenceId}/qr/print-design",
                        "/api/v1/admin/event-series/{seriesId}",
                        "/api/v1/admin/event-occurrences/{occurrenceId}",
                        "/api/v1/admin/employees/{employeeId}/administrator",
                        "/api/v1/admin/employees/{employeeId}/event-organizer",
                        "/api/v1/admin/employees/{employeeId}/view-grants/{departmentId}")
                    .authenticated()
                    .requestMatchers(
                        HttpMethod.DELETE,
                        "/api/v1/admin/qr-print-backgrounds/{id}",
                        "/api/v1/admin/employees/{employeeId}/administrator",
                        "/api/v1/admin/employees/{employeeId}/event-organizer",
                        "/api/v1/admin/employees/{employeeId}/view-grants/{departmentId}")
                    .authenticated()
                    .requestMatchers("/api/v1/me/check-ins", "/api/v1/me/check-ins/today")
                    .hasAuthority(BearerAuthenticationFilter.SELF_CHECK_IN)
                    .requestMatchers(HttpMethod.POST, "/api/v1/me/event-attendances")
                    .hasAuthority(BearerAuthenticationFilter.SELF_CHECK_IN)
                    .anyRequest()
                    .denyAll())
        .exceptionHandling(
            errors ->
                errors
                    .authenticationEntryPoint(
                        (request, response, exception) -> {
                          response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                          ApiProblems.write(
                              response,
                              json,
                              HttpStatus.UNAUTHORIZED,
                              "authentication_required",
                              "A valid development bearer token is required.");
                        })
                    .accessDeniedHandler(
                        (request, response, exception) ->
                            ApiProblems.write(
                                response,
                                json,
                                HttpStatus.FORBIDDEN,
                                "access_denied",
                                "The authenticated user cannot access this resource.")))
        .addFilterBefore(
            new BearerAuthenticationFilter(identities, json), AnonymousAuthenticationFilter.class)
        .build();
  }
}
