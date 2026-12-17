package jp.example.attendance.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import jp.example.attendance.identity.IdentityProvider.Identity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DemoIdentityProviderTest {
  private final UUID workspace = UUID.randomUUID();
  private final PublicDemoTokenService tokens = new PublicDemoTokenService(randomToken());

  @AfterEach
  void clearActor() {
    DemoWorkspaceContext.clear();
  }

  @Test
  void bothProfilesResolveTheSeededEmployeesAndRestrictTheObserver() {
    record Account(String key, int number, boolean checkIn) {}
    var accounts =
        List.of(
            new Account("a", 1, true),
            new Account("b", 2, true),
            new Account("observer", 3, false),
            new Account("manager", 4, true),
            new Account("admin", 5, true),
            new Account("scoped-admin", 6, true),
            new Account("unassigned", 7, true),
            new Account("section-manager", 13, true),
            new Account("division-head", 12, true),
            new Account("team-lead", 14, true),
            new Account("organizer", 10, true),
            new Account("combined", 11, true));
    var keys = accounts.stream().map(account -> randomToken()).toList();
    // Fixed actors must never consult the external identity registry.
    var local =
        new DemoIdentityProvider(
            keys.get(0),
            keys.get(1),
            keys.get(2),
            keys.get(3),
            keys.get(4),
            keys.get(5),
            keys.get(6),
            keys.get(7),
            keys.get(8),
            keys.get(9),
            keys.get(10),
            keys.get(11),
            "",
            null);
    var browser = new PublicDemoIdentityProvider(tokens, null);
    for (int index = 0; index < accounts.size(); index++) {
      var account = accounts.get(index);
      var id =
          UUID.fromString(
              String.format(Locale.ROOT, "00000000-0000-4000-8000-%012d", account.number()));
      var expected = new Identity(id, account.checkIn());
      DemoWorkspaceContext.set(
          new DemoWorkspaceContext.Workspace(workspace, "example", account.key()));
      assertThat(local.authenticate(keys.get(index))).as(account.key()).contains(expected);
      assertThat(browser.authenticate(tokens.issue(workspace, account.key())))
          .as(account.key())
          .contains(expected);
    }
    assertThat(local.authenticate(randomToken())).isEmpty();
    assertThat(local.authenticate("invalid")).isEmpty();
  }

  @Test
  void verifyWorkspaceAndActiveActorBeforeLookingUpAnExternalIdentity() {
    var browser = new PublicDemoIdentityProvider(tokens, null);
    String signed = tokens.issue(workspace, "pending");
    assertThat(browser.authenticate(signed)).isEmpty();
    DemoWorkspaceContext.set(new DemoWorkspaceContext.Workspace(workspace, "example", "a"));
    assertThat(browser.authenticate(signed)).isEmpty();
    assertThat(browser.authenticate(tokens.issue(UUID.randomUUID(), "a"))).isEmpty();
    assertThat(browser.authenticate(tokens.issue(workspace, "unknown"))).isEmpty();
    assertThat(browser.authenticate(tokens.issue(workspace, "a") + "x")).isEmpty();
  }

  @Test
  void rejectMissingRequiredAndDuplicateDevelopmentTokensIncludingPending() {
    String first = randomToken();
    assertThatIllegalStateException().isThrownBy(() -> minimum("", ""));
    assertThatIllegalStateException().isThrownBy(() -> minimum(first, first));
    assertThatIllegalStateException().isThrownBy(() -> minimum(first, "short"));
    assertThat(minimum(first, "").authenticate(first)).isPresent();
  }

  private static DemoIdentityProvider minimum(String employeeA, String pending) {
    return new DemoIdentityProvider(
        employeeA, randomToken(), randomToken(), "", "", "", "", "", "", "", "", "", pending, null);
  }

  private static String randomToken() {
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
