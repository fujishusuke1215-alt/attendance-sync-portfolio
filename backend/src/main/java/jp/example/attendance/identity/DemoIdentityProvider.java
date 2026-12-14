package jp.example.attendance.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("dev & !public-demo")
class DemoIdentityProvider implements IdentityProvider {
  private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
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
            new DemoAccount(1, employeeA),
            new DemoAccount(2, employeeB),
            new DemoAccount(3, observer),
            new DemoAccount(4, manager),
            new DemoAccount(5, admin),
            new DemoAccount(6, scopedAdmin),
            new DemoAccount(7, unassigned),
            new DemoAccount(13, sectionManager),
            new DemoAccount(12, divisionHead),
            new DemoAccount(14, teamLead),
            new DemoAccount(10, organizer),
            new DemoAccount(11, combined));
    var used = new HashSet<String>();
    var available = new ArrayList<Credential>();
    for (var account : configured) {
      String token = account.token();
      if (token.isEmpty() && account.number() > 3) continue;
      if (!TOKEN_FORMAT.matcher(token).matches() || !used.add(token)) {
        throw new IllegalStateException("Set distinct 43-character development bearer tokens.");
      }

      // The development employee IDs also identify the demo seed rows and existing A/B punches.
      UUID employeeId =
          UUID.fromString(
              "00000000-0000-4000-8000-" + String.format(Locale.ROOT, "%012d", account.number()));
      available.add(
          new Credential(
              token.getBytes(StandardCharsets.US_ASCII),
              new Identity(employeeId, account.number() != 3)));
    }
    if (!zacPending.isEmpty()) {
      if (!TOKEN_FORMAT.matcher(zacPending).matches() || !used.add(zacPending)) {
        throw new IllegalStateException("Set a distinct 43-character development bearer token.");
      }
      var claim =
          new VerifiedExternalIdentity(
              UUID.fromString("10000000-0000-4000-8000-000000000001"),
              UUID.fromString("20000000-0000-4000-8000-000000000011"),
              "new.hire@example.invalid",
              "架空の新入社員");
      available.add(new Credential(zacPending.getBytes(StandardCharsets.US_ASCII), null, claim));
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
        .map(
            credential ->
                credential.externalIdentity() == null
                    ? credential.identity()
                    : externalIdentities.authenticate(credential.externalIdentity()))
        .findFirst();
  }

  private record DemoAccount(int number, String token) {}

  private record Credential(
      byte[] token, Identity identity, VerifiedExternalIdentity externalIdentity) {
    Credential(byte[] token, Identity identity) {
      this(token, identity, null);
    }
  }
}
