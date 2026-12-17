package jp.example.attendance.accesslog;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Local-only fictional card assignments. Raw card identifiers are never persisted. */
@Component
@Profile("dev | public-demo")
class DemoAccessCardResolver {
  static final String CARD_A_1 = "DEMO-CARD-A-1";
  static final String CARD_A_2 = "DEMO-CARD-A-2";
  static final String CARD_B_1 = "DEMO-CARD-B-1";
  static final String CARD_C_1 = "DEMO-CARD-C-1";
  static final String CARD_D_1 = "DEMO-CARD-D-1";
  static final String CARD_MANAGER_1 = "DEMO-CARD-MANAGER-1";

  private static final Map<String, UUID> EMPLOYEES =
      Map.of(
          CARD_A_1,
          UUID.fromString("00000000-0000-4000-8000-000000000001"),
          CARD_A_2,
          UUID.fromString("00000000-0000-4000-8000-000000000001"),
          CARD_B_1,
          UUID.fromString("00000000-0000-4000-8000-000000000002"),
          CARD_C_1,
          UUID.fromString("00000000-0000-4000-8000-000000000008"),
          CARD_D_1,
          UUID.fromString("00000000-0000-4000-8000-000000000009"),
          CARD_MANAGER_1,
          UUID.fromString("00000000-0000-4000-8000-000000000004"),
          "DEMO-CARD-QUALITY-1",
          UUID.fromString("00000000-0000-4000-8000-000000000015"),
          "DEMO-CARD-QUALITY-2",
          UUID.fromString("00000000-0000-4000-8000-000000000016"),
          "DEMO-CARD-QUALITY-4",
          UUID.fromString("00000000-0000-4000-8000-000000000017"),
          "DEMO-CARD-QUALITY-3",
          UUID.fromString("00000000-0000-4000-8000-000000000018"));

  static Set<UUID> candidateEmployeeIds() {
    return Set.copyOf(EMPLOYEES.values());
  }

  UUID employeeFor(String cardIdentifier, Set<UUID> existingEmployees) {
    UUID owner = EMPLOYEES.get(cardIdentifier);
    return owner != null && existingEmployees.contains(owner) ? owner : null;
  }
}
