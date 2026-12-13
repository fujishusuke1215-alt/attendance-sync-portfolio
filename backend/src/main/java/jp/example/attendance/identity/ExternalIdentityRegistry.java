package jp.example.attendance.identity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Resolves fictional verified identities without treating them as organization records. */
@Repository
public class ExternalIdentityRegistry {
  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  ExternalIdentityRegistry(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public IdentityProvider.Identity authenticate(VerifiedExternalIdentity claim) {
    lockOrganizationSync();
    String email = CorporateEmail.normalize(claim.verifiedEmail());
    var existing = findSubject(claim.tenantId(), claim.objectId(), true);
    if (existing.isPresent()) return identity(existing.get(), claim);

    UUID shadowId = UUID.randomUUID();
    insertPending(shadowId, claim, email, safeName(claim.displayName()));
    return new IdentityProvider.Identity(
        shadowId, true, claim, IdentityProvider.AccountState.PENDING);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Optional<UUID> employeeForPersonalAccess(IdentityProvider.Identity identity) {
    if (identity.externalIdentity() == null) {
      return jdbc.sql("SELECT id FROM employees WHERE id = :id AND active FOR SHARE")
          .param("id", identity.employeeId())
          .query(UUID.class)
          .optional();
    }

    lockOrganizationSync();
    var row =
        findSubject(
                identity.externalIdentity().tenantId(),
                identity.externalIdentity().objectId(),
                true)
            .orElse(null);
    if (row == null || row.state().equals("disabled")) return Optional.empty();
    if (row.state().equals("pending")) return Optional.of(row.id());
    return jdbc.sql("SELECT id FROM employees WHERE id = :id AND active FOR SHARE")
        .param("id", row.employeeId())
        .query(UUID.class)
        .optional();
  }

  public void lockForOrganizationSync() {
    lockOrganizationSync();
    jdbc.sql("SELECT id FROM employee_external_identities ORDER BY tenant_id, object_id FOR UPDATE")
        .query(UUID.class)
        .list();
  }

  public List<PendingIdentity> pendingIdentities() {
    return jdbc.sql(
            "SELECT id, verified_email_normalized, display_name FROM employee_external_identities "
                + "WHERE state = 'pending' ORDER BY id")
        .query(
            (row, index) ->
                new PendingIdentity(
                    row.getObject("id", UUID.class),
                    row.getString("verified_email_normalized"),
                    row.getString("display_name")))
        .list();
  }

  public boolean canLinkToEmployee(UUID employeeId) {
    return employeeId == null || !isEmployeeAlreadyLinked(employeeId);
  }

  public void linkPending(UUID pendingId, UUID employeeId, int mergedCheckIns) {
    jdbc.sql(
            "UPDATE employee_external_identities SET state = 'linked', employee_id = :employee, "
                + "verified_email_normalized = NULL, linked_at = clock_timestamp(), "
                + "merged_check_in_count = merged_check_in_count + :merged "
                + "WHERE id = :id AND state = 'pending'")
        .param("employee", employeeId)
        .param("merged", mergedCheckIns)
        .param("id", pendingId)
        .update();
  }

  public void setLinkedIdentityStates() {
    jdbc.sql(
            "UPDATE employee_external_identities identity SET state = "
                + "CASE WHEN employee.active THEN 'linked' ELSE 'disabled' END "
                + "FROM employees employee WHERE identity.employee_id = employee.id "
                + "AND identity.state IN ('linked', 'disabled')")
        .update();
  }

  private Optional<IdentityRow> findSubject(UUID tenant, UUID object, boolean forUpdate) {
    return jdbc.sql(
            "SELECT id, state, employee_id, verified_email_normalized, display_name "
                + "FROM employee_external_identities WHERE tenant_id = :tenant AND object_id = :object"
                + (forUpdate ? " FOR UPDATE" : ""))
        .param("tenant", tenant)
        .param("object", object)
        .query(
            (row, index) ->
                new IdentityRow(
                    row.getObject("id", UUID.class),
                    row.getString("state"),
                    row.getObject("employee_id", UUID.class),
                    row.getString("verified_email_normalized"),
                    row.getString("display_name")))
        .optional();
  }

  private boolean isEmployeeAlreadyLinked(UUID employeeId) {
    return jdbc.sql(
            "SELECT EXISTS (SELECT 1 FROM employee_external_identities "
                + "WHERE employee_id = :employee AND state IN ('linked', 'disabled'))")
        .param("employee", employeeId)
        .query(Boolean.class)
        .single();
  }

  private void insertPending(
      UUID id, VerifiedExternalIdentity claim, String email, String displayName) {
    jdbc.sql(
            "INSERT INTO employee_external_identities "
                + "(id, tenant_id, object_id, state, employee_id, verified_email_normalized, display_name, linked_at) "
                + "VALUES (:id, :tenant, :object, 'pending', NULL, :email, :name, NULL)")
        .param("id", id)
        .param("tenant", claim.tenantId())
        .param("object", claim.objectId())
        .param("email", email)
        .param("name", displayName)
        .update();
  }

  private static IdentityProvider.Identity identity(
      IdentityRow row, VerifiedExternalIdentity claim) {
    UUID employeeId =
        row.state().equals("pending") || row.employeeId() == null ? row.id() : row.employeeId();
    boolean canCheckIn = !row.state().equals("disabled");
    var state =
        switch (row.state()) {
          case "pending" -> IdentityProvider.AccountState.PENDING;
          case "linked" -> IdentityProvider.AccountState.LINKED;
          default -> IdentityProvider.AccountState.DISABLED;
        };
    return new IdentityProvider.Identity(employeeId, canCheckIn, claim, state);
  }

  private static String safeName(String name) {
    if (name == null || name.isBlank()) return "ZAC連携待ち";
    return name.trim();
  }

  private void lockOrganizationSync() {
    // Shared with OrganizationSyncRepository; identity linking and a full snapshot serialize.
    template.execute("SELECT pg_advisory_xact_lock(271828, 182845)");
  }

  public record PendingIdentity(UUID id, String email, String displayName) {}

  record IdentityRow(UUID id, String state, UUID employeeId, String email, String displayName) {}
}
