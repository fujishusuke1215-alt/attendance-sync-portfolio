package jp.example.attendance.checkin;

import java.io.Serial;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.checkinqr.CheckInQrService;
import jp.example.attendance.identity.ExternalIdentityRegistry;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.qr.QrTokens;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class CheckInService {
  private static final ZoneId ATTENDANCE_ZONE = ZoneId.of("Asia/Tokyo");

  private final CheckInRepository repository;
  private final CheckInQrService qr;
  private final Clock clock;
  private final ExternalIdentityRegistry identities;

  CheckInService(
      CheckInRepository repository,
      CheckInQrService qr,
      Clock clock,
      ExternalIdentityRegistry identities) {
    this.repository = repository;
    this.qr = qr;
    this.clock = clock;
    this.identities = identities;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public CheckIn.Result checkIn(Identity identity, String qrToken) {
    UUID employeeId =
        identities.employeeForPersonalAccess(identity).orElseThrow(UnavailableIdentity::new);
    if (!QrTokens.isWellFormed(qrToken)) {
      throw new InvalidQr(QrFailure.FORMAT);
    }
    if (!qr.acceptsForCheckIn(qrToken)) {
      throw new InvalidQr(QrFailure.INACTIVE);
    }

    // Match PostgreSQL timestamp precision so rounding cannot move a punch across midnight.
    Instant checkedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
    LocalDate date = LocalDate.ofInstant(checkedAt, ATTENDANCE_ZONE);
    return repository.saveIfAbsent(employeeId, new CheckIn(date, checkedAt));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  Today today(Identity identity) {
    UUID employeeId =
        identities.employeeForPersonalAccess(identity).orElseThrow(UnavailableIdentity::new);
    LocalDate date = LocalDate.ofInstant(clock.instant(), ATTENDANCE_ZONE);
    return new Today(date, repository.findForDate(employeeId, date));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  List<CheckIn> month(Identity identity, YearMonth month) {
    UUID employeeId =
        identities.employeeForPersonalAccess(identity).orElseThrow(UnavailableIdentity::new);
    return repository.findForMonth(employeeId, month);
  }

  static final class UnavailableIdentity extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;
  }

  record Today(LocalDate date, Optional<CheckIn> checkIn) {}

  enum QrFailure {
    FORMAT,
    INACTIVE
  }

  static final class InvalidQr extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;

    private final QrFailure reason;

    private InvalidQr(QrFailure reason) {
      this.reason = reason;
    }

    QrFailure reason() {
      return reason;
    }
  }
}
