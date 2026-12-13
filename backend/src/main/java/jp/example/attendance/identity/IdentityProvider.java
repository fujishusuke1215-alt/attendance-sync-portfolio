package jp.example.attendance.identity;

import java.util.Optional;
import java.util.UUID;

public interface IdentityProvider {
  Optional<Identity> authenticate(String bearerToken);

  enum AccountState {
    DEMO,
    PENDING,
    LINKED,
    DISABLED
  }

  record Identity(
      UUID employeeId,
      boolean canUsePersonalCheckIns,
      VerifiedExternalIdentity externalIdentity,
      AccountState accountState) {
    public Identity(UUID employeeId, boolean canUsePersonalCheckIns) {
      this(employeeId, canUsePersonalCheckIns, null, AccountState.DEMO);
    }
  }
}
