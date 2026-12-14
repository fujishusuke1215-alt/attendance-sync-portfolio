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
    String cookie = cookieValue(request);
    boolean sessionEndpoint = path.equals("/demo/session");
    if (sessionEndpoint
        && (HttpMethod.GET.matches(request.getMethod())
            || HttpMethod.POST.matches(request.getMethod()))) {
      if (!sameOriginWrite(request, response)) return;
      DemoWorkspaceSession session;
      try {
        session = sessions.open(cookie);
      } catch (DemoWorkspaceSessions.DemoWorkspaceCapacityException full) {
        writeProblem(response, HttpStatus.SERVICE_UNAVAILABLE, "demo_capacity");
        return;
      } catch (RuntimeException unavailable) {
        writeProblem(response, HttpStatus.SERVICE_UNAVAILABLE, "demo_unavailable");
        return;
      }
      if (session.cookieValue() != null && !session.cookieValue().equals(cookie)) {
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            DemoWorkspaceSessions.COOKIE_NAME
                + "="
                + session.cookieValue()
                + "; Path=/; HttpOnly; SameSite=Lax; Max-Age="
                + DemoWorkspaceSessions.COOKIE_MAX_AGE_SECONDS
                + (request.isSecure()
                        || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))
                    ? "; Secure"
                    : ""));
      }
      request.setAttribute(SESSION_ATTRIBUTE, session);
      DemoWorkspaceContext.set(session.context());
      try {
        chain.doFilter(request, response);
      } finally {
        DemoWorkspaceContext.clear();
      }
      return;
    }

    if (path.startsWith("/api/v1/")) {
      if (!sameOriginWrite(request, response)) return;
      DemoWorkspaceSession session = sessions.find(cookie).orElse(null);
      String selected = session == null ? null : session.selectedEmployee();
      if (selected == null || !selected.equals(request.getHeader("X-Demo-Employee"))) {
        writeProblem(response, HttpStatus.UNAUTHORIZED, "authentication_required");
        return;
      }
      sessions.touch(session);
      request.setAttribute(SESSION_ATTRIBUTE, session);
      DemoWorkspaceContext.set(session.context());
      try {
        String bearer = tokens.issue(session.id(), selected);
        chain.doFilter(new BearerRequest(request, bearer), response);
      } finally {
        DemoWorkspaceContext.clear();
      }
      return;
    }
    chain.doFilter(request, response);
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
      if (!actual.getScheme().equalsIgnoreCase(scheme)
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
