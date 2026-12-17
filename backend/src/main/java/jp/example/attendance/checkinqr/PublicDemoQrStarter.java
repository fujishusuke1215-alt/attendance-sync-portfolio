package jp.example.attendance.checkinqr;

import java.util.UUID;
import jp.example.attendance.qr.QrTokens;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Issues the office QR only after a visitor explicitly starts the public demo experience. */
@Service
@Profile("public-demo")
public class PublicDemoQrStarter {
  private static final UUID DEMO_EXPERIENCE_ACTOR =
      UUID.fromString("00000000-0000-4000-8000-000000000099");

  private final CheckInQrRepository repository;
  private final QrTokens tokens;

  PublicDemoQrStarter(CheckInQrRepository repository, QrTokens tokens) {
    this.repository = repository;
    this.tokens = tokens;
  }

  @Transactional
  public String currentOrIssueForExperience() {
    CheckInQrRepository.Current current = repository.lockForChange();
    if (current.revision() == 0) {
      current = repository.advance(UUID.randomUUID());
      repository.audit(DEMO_EXPERIENCE_ACTOR, "issue", "changed", current.revision());
    }
    return tokens.forOffice(current.revision(), current.nonce());
  }
}
