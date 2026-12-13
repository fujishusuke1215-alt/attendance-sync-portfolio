package jp.example.attendance.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

final class BearerAuthenticationFilter extends OncePerRequestFilter {
  static final String SELF_CHECK_IN = "attendance:self";

  private final IdentityProvider identityProvider;

  BearerAuthenticationFilter(IdentityProvider identityProvider) {
    this.identityProvider = identityProvider;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
    if (headers.hasMoreElements()) {
      String header = headers.nextElement();
      if (!headers.hasMoreElements() && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
        identityProvider
            .authenticate(header.substring(7))
            .ifPresent(
                identity -> {
                  var authorities =
                      identity.canUsePersonalCheckIns()
                          ? List.of(new SimpleGrantedAuthority(SELF_CHECK_IN))
                          : List.<SimpleGrantedAuthority>of();
                  var context = SecurityContextHolder.createEmptyContext();
                  context.setAuthentication(
                      UsernamePasswordAuthenticationToken.authenticated(
                          identity, null, authorities));
                  SecurityContextHolder.setContext(context);
                });
      }
    }
    chain.doFilter(request, response);
  }
}
