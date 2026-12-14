package jp.example.attendance.demo;

import java.time.Clock;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Adds one previous-day check-in only for the current workspace's pending demo identity. */
@Service
@Profile("public-demo")
class DemoPendingCheckInSeeder {
  private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
  private static final UUID TENANT = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private static final UUID SUBJECT = UUID.fromString("20000000-0000-4000-8000-000000000011");
  private final JdbcClient jdbc;
  private final Clock clock;

  DemoPendingCheckInSeeder(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  Result seed() {
    boolean pending =
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM employee_external_identities "
                    + "WHERE tenant_id = :tenant AND object_id = :subject AND state = 'pending')")
            .param("tenant", TENANT)
            .param("subject", SUBJECT)
            .query(Boolean.class)
            .single();
    if (!pending) return new Result("pending_identity_required", null, null);

    var date = clock.withZone(TOKYO).instant().atZone(TOKYO).toLocalDate().minusDays(1);
    var recorded = OffsetDateTime.of(date, LocalTime.of(9, 0), ZoneOffset.ofHours(9));
    int inserted =
        jdbc.sql(
                "INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) "
                    + "SELECT id, :date, :checkedAt FROM employee_external_identities "
                    + "WHERE tenant_id = :tenant AND object_id = :subject AND state = 'pending' "
                    + "ON CONFLICT (employee_id, attendance_date) DO NOTHING")
            .param("date", date)
            .param("checkedAt", recorded)
            .param("tenant", TENANT)
            .param("subject", SUBJECT)
            .update();
    return new Result(inserted == 1 ? "created" : "already_present", date, recorded);
  }

  record Result(String outcome, java.time.LocalDate date, OffsetDateTime checkedAt) {}
}
