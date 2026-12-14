package jp.example.attendance.identity;

import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.demo.DemoAccountDirectory;
import jp.example.attendance.demo.DemoWorkspaceContext;
import jp.example.attendance.demo.PublicDemoTokenService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("public-demo")
class PublicDemoIdentityProvider implements IdentityProvider {
  private static final VerifiedExternalIdentity PENDING_CLAIM =
      new VerifiedExternalIdentity(
          UUID.fromString("10000000-0000-4000-8000-000000000001"),
          UUID.fromString("20000000-0000-4000-8000-000000000011"),
          "new.hire@example.invalid",
          "架空の新入社員");

  private final PublicDemoTokenService tokens;
  private final ExternalIdentityRegistry externalIdentities;

  PublicDemoIdentityProvider(
      PublicDemoTokenService tokens, ExternalIdentityRegistry externalIdentities) {
    this.tokens = tokens;
    this.externalIdentities = externalIdentities;
  }

  @Override
  public Optional<Identity> authenticate(String bearerToken) {
    var verified = tokens.verify(bearerToken);
    if (verified == null) return Optional.empty();
    DemoWorkspaceContext.Workspace workspace;
    try {
      workspace = DemoWorkspaceContext.current();
    } catch (IllegalStateException noWorkspace) {
      return Optional.empty();
    }
    if (!workspace.id().equals(verified.workspaceId())
        || !verified.employee().equals(workspace.actor())) return Optional.empty();
    if (verified.employee().equals("pending"))
      return Optional.of(externalIdentities.authenticate(PENDING_CLAIM));
    return DemoAccountDirectory.employeeId(verified.employee())
        .map(employeeId -> new Identity(employeeId, !verified.employee().equals("observer")));
  }
}
