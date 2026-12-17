package jp.example.attendance.demo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import jp.example.attendance.identity.ExternalIdentityRegistry;
import jp.example.attendance.identity.IdentityProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("dev & !public-demo")
class DemoIdentityProvider implements IdentityProvider {
  private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
  private static final Set<String> REQUIRED = Set.of("a", "b", "observer");
  private final List<Credential> credentials;
  private final ExternalIdentityRegistry externalIdentities;

  DemoIdentityProvider(
      @Value("${ATTENDANCE_DEV_TOKEN_A:}") String employeeA,
      @Value("${ATTENDANCE_DEV_TOKEN_B:}") String employeeB,
      @Value("${ATTENDANCE_DEV_TOKEN_OBSERVER:}") String observer,
      @Value("${ATTENDANCE_DEV_TOKEN_MANAGER:}") String manager,
      @Value("${ATTENDANCE_DEV_TOKEN_ADMIN:}") String admin,
      @Value("${ATTENDANCE_DEV_TOKEN_SCOPED_ADMIN:}") String scopedAdmin,
      @Value("${ATTENDANCE_DEV_TOKEN_UNASSIGNED:}") String unassigned,
      @Value("${ATTENDANCE_DEV_TOKEN_SECTION_MANAGER:}") String sectionManager,
      @Value("${ATTENDANCE_DEV_TOKEN_DIVISION_HEAD:}") String divisionHead,
      @Value("${ATTENDANCE_DEV_TOKEN_TEAM_LEAD:}") String teamLead,
      @Value("${ATTENDANCE_DEV_TOKEN_ORGANIZER:}") String organizer,
      @Value("${ATTENDANCE_DEV_TOKEN_COMBINED:}") String combined,
      @Value("${ATTENDANCE_DEV_TOKEN_ZAC_PENDING:}") String zacPending,
      ExternalIdentityRegistry externalIdentities) {
    this.externalIdentities = externalIdentities;
    var configured =
        List.of(
            new DemoAccount("a", employeeA),
            new DemoAccount("b", employeeB),
            new DemoAccount("observer", observer),
            new DemoAccount("manager", manager),
            new DemoAccount("admin", admin),
            new DemoAccount("scoped-admin", scopedAdmin),
            new DemoAccount("unassigned", unassigned),
            new DemoAccount("section-manager", sectionManager),
            new DemoAccount("division-head", divisionHead),
            new DemoAccount("team-lead", teamLead),
            new DemoAccount("organizer", organizer),
            new DemoAccount("combined", combined),
            new DemoAccount("pending", zacPending));
    var used = new HashSet<String>();
    var available = new ArrayList<Credential>();
    for (var account : configured) {
      String token = account.token();
      if (token.isEmpty() && !REQUIRED.contains(account.actor())) continue;
      if (!TOKEN_FORMAT.matcher(token).matches() || !used.add(token)) {
        throw new IllegalStateException("Set distinct 43-character development bearer tokens.");
      }
      available.add(new Credential(token.getBytes(StandardCharsets.US_ASCII), account.actor()));
    }
    credentials = List.copyOf(available);
  }

  @Override
  public Optional<Identity> authenticate(String bearerToken) {
    if (!TOKEN_FORMAT.matcher(bearerToken).matches()) {
      return Optional.empty();
    }
    byte[] provided = bearerToken.getBytes(StandardCharsets.US_ASCII);
    return credentials.stream()
        .filter(credential -> MessageDigest.isEqual(credential.token(), provided))
        .findFirst()
        .flatMap(
            credential -> DemoAccountDirectory.resolve(credential.actor(), externalIdentities));
  }

  private record DemoAccount(String actor, String token) {}

  private record Credential(byte[] token, String actor) {}
}
