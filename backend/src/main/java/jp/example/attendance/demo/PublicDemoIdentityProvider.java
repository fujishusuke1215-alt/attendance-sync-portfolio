package jp.example.attendance.demo;

import java.util.Optional;
import jp.example.attendance.identity.ExternalIdentityRegistry;
import jp.example.attendance.identity.IdentityProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("public-demo")
class PublicDemoIdentityProvider implements IdentityProvider {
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
    return DemoWorkspaceContext.find()
        .filter(workspace -> workspace.id().equals(verified.workspaceId()))
        .filter(workspace -> verified.employee().equals(workspace.actor()))
        .flatMap(workspace -> DemoAccountDirectory.resolve(workspace.actor(), externalIdentities));
  }
}
