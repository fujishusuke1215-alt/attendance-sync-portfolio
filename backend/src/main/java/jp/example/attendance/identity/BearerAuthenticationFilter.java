package jp.example.attendance.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import jp.example.attendance.web.ApiProblems;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

final class BearerAuthenticationFilter extends OncePerRequestFilter {
  static final String SELF_CHECK_IN = "attendance:self";

  private final IdentityProvider identityProvider;

  private final JsonMapper json;

  BearerAuthenticationFilter(IdentityProvider identityProvider, JsonMapper json) {
    this.json = json;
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
        // Authentication runs before MVC's database error handler.
        Optional<IdentityProvider.Identity> resolved;
        try {
          resolved = identityProvider.authenticate(header.substring(7));
        } catch (DataAccessResourceFailureException
            | CannotCreateTransactionException unavailable) {
          ApiProblems.write(
              response,
              json,
              HttpStatus.SERVICE_UNAVAILABLE,
              "database_unavailable",
              "The database is temporarily unavailable.");
          return;
        }
        resolved.ifPresent(
            identity -> {
              var authorities =
                  identity.canUsePersonalCheckIns()
                      ? List.of(new SimpleGrantedAuthority(SELF_CHECK_IN))
                      : List.<SimpleGrantedAuthority>of();
              var context = SecurityContextHolder.createEmptyContext();
              context.setAuthentication(
                  UsernamePasswordAuthenticationToken.authenticated(identity, null, authorities));
              SecurityContextHolder.setContext(context);
            });
      }
    }
    chain.doFilter(request, response);
  }
}
