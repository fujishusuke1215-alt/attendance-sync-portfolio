package jp.example.attendance.demo;

import static jp.example.attendance.demo.DemoAccountDirectory.PENDING_CLAIM;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;
import jp.example.attendance.checkin.CheckIn;
import jp.example.attendance.checkin.CheckInRepository;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.identity.OrganizationSnapshotLock;
import jp.example.attendance.web.ApiProblems;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

/** Adds one previous-day check-in only for the current workspace's pending demo identity. */
@Service
@Profile("public-demo")
class DemoPendingCheckInSeeder {
  private static final ZoneId JST = ZoneId.of("Asia/Tokyo");
  private final JdbcClient jdbc;
  private final Clock clock;
  private final AdministratorAccess administrators;
  private final OrganizationSnapshotLock snapshot;
  private final CheckInRepository checkIns;

  DemoPendingCheckInSeeder(
      JdbcClient jdbc,
      Clock clock,
      AdministratorAccess administrators,
      OrganizationSnapshotLock snapshot,
      CheckInRepository checkIns) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.administrators = administrators;
    this.snapshot = snapshot;
    this.checkIns = checkIns;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Result seed(UUID actor) {
    // Match organization sync's lock order. A queued write must re-check both identities.
    administrators.lockAssignmentsForRead();
    if (!administrators.allows(actor)) {
      throw new ErrorResponseException(
          HttpStatus.FORBIDDEN,
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required."),
          null);
    }
    snapshot.acquire();
    var pending =
        jdbc.sql(
                """
        SELECT id FROM employee_external_identities
        WHERE tenant_id = :tenant AND object_id = :subject AND state = 'pending'
        """)
            .param("tenant", PENDING_CLAIM.tenantId())
            .param("subject", PENDING_CLAIM.objectId())
            .query(UUID.class)
            .optional();
    if (pending.isEmpty()) return new Result("pending_identity_required", null, null);

    var today = LocalDate.now(clock.withZone(JST));
    if (checkIns.findForDate(pending.get(), today).isEmpty())
      return new Result("check_in_required", null, null);

    var date = today.minusDays(1);
    var recorded = date.atTime(LocalTime.of(9, 0)).atZone(JST).toInstant();
    var saved = checkIns.saveIfAbsent(pending.get(), new CheckIn(date, recorded));
    return new Result(
        saved.created() ? "created" : "already_present",
        date,
        saved.checkIn().checkedAt().atZone(JST).toOffsetDateTime());
  }

  record Result(String outcome, LocalDate date, OffsetDateTime checkedAt) {}
}
