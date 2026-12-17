package jp.example.attendance.demo;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.identity.ExternalIdentityRegistry;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.identity.VerifiedExternalIdentity;

/** Fictional account keys shared with the React demo selector. */
final class DemoAccountDirectory {
  static final VerifiedExternalIdentity PENDING_CLAIM =
      new VerifiedExternalIdentity(
          UUID.fromString("10000000-0000-4000-8000-000000000001"),
          UUID.fromString("20000000-0000-4000-8000-000000000011"),
          "new.hire@example.invalid",
          "架空の新入社員");

  private static final Map<String, Integer> ACCOUNT_NUMBERS =
      Map.ofEntries(
          Map.entry("a", 1),
          Map.entry("b", 2),
          Map.entry("observer", 3),
          Map.entry("manager", 4),
          Map.entry("admin", 5),
          Map.entry("scoped-admin", 6),
          Map.entry("unassigned", 7),
          Map.entry("organizer", 10),
          Map.entry("combined", 11),
          Map.entry("division-head", 12),
          Map.entry("section-manager", 13),
          Map.entry("team-lead", 14));

  private DemoAccountDirectory() {}

  static boolean contains(String employee) {
    return "pending".equals(employee) || ACCOUNT_NUMBERS.containsKey(employee);
  }

  // Resolve a verified actor only. The pending account must follow the current database link.
  static Optional<Identity> resolve(String actor, ExternalIdentityRegistry externalIdentities) {
    if ("pending".equals(actor)) return Optional.of(externalIdentities.authenticate(PENDING_CLAIM));
    return employeeId(actor).map(id -> new Identity(id, !"observer".equals(actor)));
  }

  static Optional<UUID> employeeId(String employee) {
    Integer number = ACCOUNT_NUMBERS.get(employee);
    return number == null
        ? Optional.empty()
        : Optional.of(
            UUID.fromString(
                "00000000-0000-4000-8000-"
                    + String.format(java.util.Locale.ROOT, "%012d", number)));
  }
}
