package jp.example.attendance.team;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import jp.example.attendance.event.EventAttendanceViewRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class TeamAttendanceService {
  private final OrganizationRepository organization;
  private final EventAttendanceViewRepository events;

  TeamAttendanceService(OrganizationRepository organization, EventAttendanceViewRepository events) {
    this.organization = organization;
    this.events = events;
  }

  Optional<OrganizationRepository.EmployeeProfile> profile(UUID employeeId) {
    return organization.profile(employeeId);
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<TeamAttendance> attendance(UUID viewerId, LocalDate date) {
    // Use one snapshot for the grant check and the member list if assignments change concurrently.
    if (!organization.hasAttendanceScope(viewerId)) return Optional.empty();
    return Optional.of(
        new TeamAttendance(
            date, organization.attendance(viewerId, date), events.forTeam(viewerId, date)));
  }
}
