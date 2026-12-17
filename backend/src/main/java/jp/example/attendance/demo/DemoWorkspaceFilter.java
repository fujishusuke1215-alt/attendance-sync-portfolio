package jp.example.attendance.demo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("public-demo")
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class DemoWorkspaceFilter extends OncePerRequestFilter {
  static final String SESSION_ATTRIBUTE = "jp.example.attendance.demo.DemoWorkspaceSession";
  private static final Set<String> WRITE_METHODS =
      Set.of(HttpMethod.POST.name(), HttpMethod.PUT.name(), HttpMethod.DELETE.name(), "PATCH");

  private final DemoWorkspaceSessions sessions;
  private final PublicDemoTokenService tokens;
  private final JsonMapper json;

  DemoWorkspaceFilter(
      DemoWorkspaceSessions sessions, PublicDemoTokenService tokens, JsonMapper json) {
    this.sessions = sessions;
    this.tokens = tokens;
    this.json = json;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    secureHeaders(response);
    String path = request.getRequestURI();
    boolean sessionEndpoint = path.equals("/demo/session");
    boolean experienceEndpoint = path.equals("/demo/experience/office-check-in");
    boolean reset = path.equals("/demo/reset") && HttpMethod.POST.matches(request.getMethod());
    boolean api = path.startsWith("/api/v1/");
    boolean entry =
        (sessionEndpoint || experienceEndpoint)
            && (HttpMethod.GET.matches(request.getMethod())
                || HttpMethod.POST.matches(request.getMethod()));
    if (!reset && !entry && !api) {
      chain.doFilter(request, response);
      return;
    }
    if (!sameOriginWrite(request, response)) return;

    DemoWorkspaceSession session;
    String cookie = cookieValue(request);
    // Only translate failures during session lookup and provisioning. MVC owns API errors.
    try {
      session = sessionEndpoint ? sessions.open(cookie) : sessions.find(cookie).orElse(null);
      if (reset) {
        if (session != null) sessions.reset(session);
        setCookie(request, response, "", 0);
        response.setStatus(HttpStatus.NO_CONTENT.value());
        return;
      }
      if (api
          && (session == null
              || session.selectedEmployee() == null
              || !session.selectedEmployee().equals(request.getHeader("X-Demo-Employee"))
              || !sessions.touch(session))) {
        writeProblem(response, HttpStatus.UNAUTHORIZED, "authentication_required");
        return;
      }
    } catch (DemoWorkspaceSessions.DemoWorkspaceCapacityException full) {
      writeProblem(response, HttpStatus.SERVICE_UNAVAILABLE, "demo_capacity");
      return;
    } catch (RuntimeException unavailable) {
      writeProblem(response, HttpStatus.SERVICE_UNAVAILABLE, "demo_unavailable");
      return;
    }
    if (session == null) {
      writeProblem(response, HttpStatus.UNAUTHORIZED, "demo_session_required");
      return;
    }
    if (session.newWorkspace()) {
      setCookie(
          request, response, session.cookieValue(), DemoWorkspaceSessions.COOKIE_MAX_AGE_SECONDS);
    }
    request.setAttribute(SESSION_ATTRIBUTE, session);
    DemoWorkspaceContext.set(session.context());
    try {
      HttpServletRequest authenticated =
          api
              ? new BearerRequest(request, tokens.issue(session.id(), session.selectedEmployee()))
              : request;
      chain.doFilter(authenticated, response);
    } finally {
      DemoWorkspaceContext.clear();
    }
  }

  private static void setCookie(
      HttpServletRequest request, HttpServletResponse response, String value, int age) {
    boolean secure =
        request.isSecure()
            || "https"
                .equalsIgnoreCase(firstForwarded(request.getHeader("X-Forwarded-Proto"), null));
    response.addHeader(
        HttpHeaders.SET_COOKIE,
        DemoWorkspaceSessions.COOKIE_NAME
            + "="
            + value
            + "; Path=/; HttpOnly; SameSite=Lax; Max-Age="
            + age
            + (secure ? "; Secure" : ""));
  }

  private static final class BearerRequest extends HttpServletRequestWrapper {
    private final String bearer;

    private BearerRequest(HttpServletRequest request, String bearer) {
      super(request);
      this.bearer = bearer;
    }

    @Override
    public String getHeader(String name) {
      return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)
          ? "Bearer " + bearer
          : super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
      return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)
          ? Collections.enumeration(java.util.List.of("Bearer " + bearer))
          : super.getHeaders(name);
    }
  }

  private boolean sameOriginWrite(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    if (!WRITE_METHODS.contains(request.getMethod())) return true;
    String origin = request.getHeader(HttpHeaders.ORIGIN);
    String scheme = firstForwarded(request.getHeader("X-Forwarded-Proto"), request.getScheme());
    String host = firstForwarded(request.getHeader("X-Forwarded-Host"), request.getHeader("Host"));
    if (origin == null || host == null) {
      writeProblem(response, HttpStatus.FORBIDDEN, "access_denied");
      return false;
    }
    try {
      URI actual = URI.create(origin);
      if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
          || !scheme.equalsIgnoreCase(actual.getScheme())
          || actual.getHost() == null
          || actual.getRawUserInfo() != null
          || actual.getRawAuthority() == null
          || !actual.getRawAuthority().equalsIgnoreCase(host)
          || (actual.getRawPath() != null && !actual.getRawPath().isEmpty())
          || actual.getQuery() != null
          || actual.getFragment() != null) {
        writeProblem(response, HttpStatus.FORBIDDEN, "access_denied");
        return false;
      }
      return true;
    } catch (IllegalArgumentException invalidOrigin) {
      writeProblem(response, HttpStatus.FORBIDDEN, "access_denied");
      return false;
    }
  }

  private void writeProblem(HttpServletResponse response, HttpStatus status, String code)
      throws IOException {
    response.setStatus(status.value());
    response.setContentType("application/problem+json;charset=UTF-8");
    json.writeValue(
        response.getOutputStream(), java.util.Map.of("status", status.value(), "code", code));
  }

  private static String cookieValue(HttpServletRequest request) {
    Cookie[] cookies = request.getCookies();
    if (cookies == null) return null;
    return Arrays.stream(cookies)
        .filter(cookie -> cookie.getName().equals(DemoWorkspaceSessions.COOKIE_NAME))
        .map(Cookie::getValue)
        .findFirst()
        .orElse(null);
  }

  private static String firstForwarded(String forwarded, String fallback) {
    String value = forwarded == null || forwarded.isBlank() ? fallback : forwarded;
    return value == null ? null : value.split(",", 2)[0].trim();
  }

  private static void secureHeaders(HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader("Referrer-Policy", "same-origin");
    response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    response.setHeader(
        "Content-Security-Policy",
        "default-src 'self'; img-src 'self' data: blob:; object-src 'none'; "
            + "frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
  }
}
