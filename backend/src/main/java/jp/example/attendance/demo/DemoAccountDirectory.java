package jp.example.attendance.demo;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Fictional account keys shared with the React demo selector. */
public final class DemoAccountDirectory {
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

  public static boolean contains(String employee) {
    return "pending".equals(employee) || ACCOUNT_NUMBERS.containsKey(employee);
  }

  public static Optional<UUID> employeeId(String employee) {
    Integer number = ACCOUNT_NUMBERS.get(employee);
    return number == null
        ? Optional.empty()
        : Optional.of(UUID.fromString("00000000-0000-4000-8000-" + String.format("%012d", number)));
  }
}
