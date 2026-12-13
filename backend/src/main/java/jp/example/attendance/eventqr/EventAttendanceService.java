package jp.example.attendance.eventqr;

import java.io.Serial;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import jp.example.attendance.identity.ExternalIdentityRegistry;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.qr.QrTokens;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class EventAttendanceService {
  private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
  private final EventQrRepository qr;
  private final EventAttendanceRepository attendance;
  private final QrTokens tokens;
  private final Clock clock;
  private final ExternalIdentityRegistry identities;

  EventAttendanceService(
      EventQrRepository qr,
      EventAttendanceRepository attendance,
      QrTokens tokens,
      Clock clock,
      ExternalIdentityRegistry identities) {
    this.qr = qr;
    this.attendance = attendance;
    this.tokens = tokens;
    this.clock = clock;
    this.identities = identities;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Result record(Identity identity, String occurrenceId, String token) {
    UUID employee =
        identities
            .employeeForPersonalAccess(identity)
            .orElseThrow(() -> new Rejected(Failure.DENIED));
    if (!attendance.active(employee)) throw new Rejected(Failure.DENIED);
    UUID id = parseId(occurrenceId);
    if (!QrTokens.isWellFormed(token)) throw new Rejected(Failure.FORMAT);

    // Keep the series and occurrence locks through the attendance write.
    var occurrence =
        qr.shareForReceipt(id)
            .filter(event -> !event.unavailable())
            .orElseThrow(() -> new Rejected(Failure.INVALID_QR));
    var current =
        qr.current(id)
            .filter(EventQrRepository.Current::active)
            .orElseThrow(() -> new Rejected(Failure.INVALID_QR));
    if (!QrTokens.matches(tokens.forEvent(id, current.revision(), current.nonce()), token)) {
      throw new Rejected(Failure.INVALID_QR);
    }
    Instant instant = clock.instant().truncatedTo(ChronoUnit.MICROS);
    LocalDate day = LocalDate.ofInstant(instant, TOKYO);
    if (!occurrence.acceptsOn(day)) throw new Rejected(Failure.UNAVAILABLE);
    var saved = attendance.record(id, employee, day, instant);
    return new Result(
        new Receipt(id, occurrence.name(), occurrence.seriesName(), day, saved.recordedAt()),
        saved.created());
  }

  private static UUID parseId(String input) {
    if (input != null && input.length() == 36) {
      try {
        UUID id = UUID.fromString(input);
        if (id.toString().equalsIgnoreCase(input)) return id;
      } catch (IllegalArgumentException ignored) {
        // Keep the invalid QR shape response independent of the parsing failure.
      }
    }
    throw new Rejected(Failure.FORMAT);
  }

  record Receipt(
      UUID occurrenceId,
      String occurrenceName,
      String seriesName,
      LocalDate attendanceDate,
      Instant recordedAt) {}

  record Result(Receipt receipt, boolean created) {}

  enum Failure {
    DENIED,
    FORMAT,
    INVALID_QR,
    UNAVAILABLE
  }

  static final class Rejected extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;
    private final Failure failure;

    Rejected(Failure failure) {
      this.failure = failure;
    }

    Failure failure() {
      return failure;
    }
  }
}
