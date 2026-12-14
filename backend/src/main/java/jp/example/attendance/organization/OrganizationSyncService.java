package jp.example.attendance.organization;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.identity.CorporateEmail;
import jp.example.attendance.identity.ExternalIdentityRegistry;
import jp.example.attendance.organization.OrganizationSnapshot.Department;
import jp.example.attendance.organization.OrganizationSnapshot.Employee;
import jp.example.attendance.organization.OrganizationSyncRepository.DepartmentState;
import jp.example.attendance.organization.OrganizationSyncRepository.EmployeeState;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("dev | public-demo")
public class OrganizationSyncService {
  private static final Set<String> AUTOMATIC_SCOPE_POSITION_CODES =
      Set.of("DIVISION_HEAD", "DEPARTMENT_HEAD", "SECTION_HEAD");

  private final OrganizationSnapshotSource source;
  private final OrganizationSyncRepository repository;
  private final AdministratorAccess administrators;
  private final ExternalIdentityRegistry externalIdentities;

  OrganizationSyncService(
      OrganizationSnapshotSource source,
      OrganizationSyncRepository repository,
      AdministratorAccess administrators,
      ExternalIdentityRegistry externalIdentities) {
    this.source = source;
    this.repository = repository;
    this.administrators = administrators;
    this.externalIdentities = externalIdentities;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public OrganizationSyncResult synchronize(UUID actor) {
    return synchronizeSnapshot(actor, source.snapshot());
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public OrganizationSyncResult synchronize(UUID actor, OrganizationSnapshot snapshot) {
    return synchronizeSnapshot(actor, snapshot);
  }

  private OrganizationSyncResult synchronizeSnapshot(UUID actor, OrganizationSnapshot snapshot) {
    // Share the exact lock used by administrator grant/revoke and final-admin checks.
    administrators.lockAssignmentsForChange();
    repository.lockOrganizationSync();
    externalIdentities.lockForOrganizationSync();
    if (!administrators.allows(actor)) {
      repository.recordSyncAttempt(actor, "denied");
      return result("denied", 0, 0, 0, 0, 0, 0, 0, 0);
    }

    List<Department> orderedDepartments = OrganizationSnapshotValidator.validateAndOrder(snapshot);
    Map<String, Employee> incomingEmployees = employeeMap(snapshot.employees());
    Map<String, EmployeeState> currentEmployees = repository.employeesBySourceCode();
    Map<String, DepartmentState> currentDepartments = repository.departmentsBySourceCode();
    DepartmentPlan departmentPlan = planDepartments(orderedDepartments, currentDepartments);
    validateAffiliations(snapshot.employees(), departmentPlan.activeByCode());
    Map<String, UUID> pendingIdentityByCode =
        pendingIdentityMatches(snapshot.employees(), currentEmployees);

    var employeesToDeactivate = employeesToDeactivate(currentEmployees, incomingEmployees);
    if (!employeesToDeactivate.isEmpty()
        && !repository.hasActiveAdministratorOutside(employeesToDeactivate)) {
      repository.recordSyncAttempt(actor, "blocked");
      return result("last_administrator", 0, 0, 0, 0, 0, 0, 0, 0);
    }

    for (var department : orderedDepartments) {
      repository.upsertDepartment(
          departmentPlan.idsByCode().get(department.code()),
          department.code(),
          department.name(),
          department.parentCode() == null
              ? null
              : departmentPlan.idsByCode().get(department.parentCode()),
          departmentPlan.activeByCode().get(department.code()));
    }
    repository.deactivateMissingDepartments(
        orderedDepartments.stream().map(Department::code).toList());
    repository.deactivateMembershipsInInactiveDepartments();

    int deactivatedCount = 0;
    int reactivatedCount = 0;
    int affiliationsAdded = 0;
    int affiliationsRemoved = 0;
    for (var incoming : snapshot.employees()) {
      EmployeeState previous = currentEmployees.get(incoming.code());
      UUID id =
          previous == null
              ? pendingIdentityByCode.getOrDefault(incoming.code(), UUID.randomUUID())
              : previous.id();
      boolean active = incoming.active();
      String positionCode = active ? incoming.positionCode() : null;
      repository.upsertEmployee(
          id,
          incoming.code(),
          incoming.displayName(),
          active,
          positionCode,
          CorporateEmail.normalize(incoming.sourceEmail()));

      if (previous != null && previous.active() && !active) {
        repository.auditEmployeeState(actor, id, "employee_deactivated");
        deactivatedCount++;
      } else if (previous != null && !previous.active() && active) {
        repository.auditEmployeeState(actor, id, "employee_reactivated");
        reactivatedCount++;
      }

      if (!active) {
        affiliationsRemoved += repository.deactivateMemberships(id);
      } else if (incoming.departmentCodes() != null) {
        var departmentIds =
            incoming.departmentCodes().stream().map(departmentPlan.idsByCode()::get).toList();
        var changes = repository.replaceMemberships(id, departmentIds);
        affiliationsAdded += changes.added();
        affiliationsRemoved += changes.removed();
      }
    }

    for (var entry : currentEmployees.entrySet()) {
      if (incomingEmployees.containsKey(entry.getKey()) || !entry.getValue().active()) continue;
      repository.deactivateEmployee(entry.getValue().id());
      repository.auditEmployeeState(actor, entry.getValue().id(), "employee_deactivated");
      affiliationsRemoved += repository.deactivateMemberships(entry.getValue().id());
      deactivatedCount++;
    }

    var rights = repository.revokeOperationalRights(employeesToDeactivate, actor);
    var scopes = repository.reconcileAutomaticScopes(AUTOMATIC_SCOPE_POSITION_CODES, actor);
    int identitiesLinked = 0;
    int duplicateCheckInsMerged = 0;
    for (var entry : pendingIdentityByCode.entrySet()) {
      Employee incoming = incomingEmployees.get(entry.getKey());
      if (incoming == null || !incoming.active()) continue;
      EmployeeState previous = currentEmployees.get(incoming.code());
      UUID employeeId = previous == null ? entry.getValue() : previous.id();
      int merged = repository.mergeCheckIns(entry.getValue(), employeeId);
      externalIdentities.linkPending(entry.getValue(), employeeId, merged);
      identitiesLinked++;
      duplicateCheckInsMerged += merged;
    }
    externalIdentities.setLinkedIdentityStates();
    repository.recordSyncAttempt(actor, "changed");
    return new OrganizationSyncResult(
        "completed",
        snapshot.employees().size(),
        snapshot.departments().size(),
        deactivatedCount,
        reactivatedCount,
        affiliationsAdded,
        affiliationsRemoved,
        scopes.granted(),
        scopes.revoked(),
        identitiesLinked,
        duplicateCheckInsMerged);
  }

  private Map<String, UUID> pendingIdentityMatches(
      List<Employee> incoming, Map<String, EmployeeState> currentEmployees) {
    var incomingByEmail = new HashMap<String, List<Employee>>();
    incoming.stream()
        .filter(Employee::active)
        .forEach(
            employee -> {
              String email = CorporateEmail.normalize(employee.sourceEmail());
              if (email != null)
                incomingByEmail
                    .computeIfAbsent(email, ignored -> new java.util.ArrayList<>())
                    .add(employee);
            });
    var pendingByEmail = new HashMap<String, List<ExternalIdentityRegistry.PendingIdentity>>();
    externalIdentities.pendingIdentities().stream()
        .filter(pending -> pending.email() != null)
        .forEach(
            pending ->
                pendingByEmail
                    .computeIfAbsent(pending.email(), ignored -> new java.util.ArrayList<>())
                    .add(pending));

    var result = new HashMap<String, UUID>();
    for (var entry : incomingByEmail.entrySet()) {
      var candidates = entry.getValue();
      var waiting = pendingByEmail.getOrDefault(entry.getKey(), List.of());
      if (candidates.size() != 1 || waiting.size() != 1) continue;
      Employee employee = candidates.getFirst();
      EmployeeState previous = currentEmployees.get(employee.code());
      UUID currentId = previous == null ? null : previous.id();
      if (externalIdentities.canLinkToEmployee(currentId)) {
        result.put(employee.code(), waiting.getFirst().id());
      }
    }
    return Map.copyOf(result);
  }

  private static Map<String, Employee> employeeMap(List<Employee> employees) {
    var result = new HashMap<String, Employee>();
    employees.forEach(employee -> result.put(employee.code(), employee));
    return result;
  }

  private static Set<UUID> employeesToDeactivate(
      Map<String, EmployeeState> current, Map<String, Employee> incoming) {
    var result = new HashSet<UUID>();
    current.forEach(
        (code, employee) -> {
          Employee sourceEmployee = incoming.get(code);
          if (employee.active() && (sourceEmployee == null || !sourceEmployee.active())) {
            result.add(employee.id());
          }
        });
    return Set.copyOf(result);
  }

  private static DepartmentPlan planDepartments(
      List<Department> ordered, Map<String, DepartmentState> current) {
    var ids = new HashMap<String, String>();
    var active = new HashMap<String, Boolean>();
    for (var department : ordered) {
      DepartmentState previous = current.get(department.code());
      String id = previous == null ? stableDepartmentId(department.code()) : previous.id();
      boolean isActive =
          department.active() != null ? department.active() : previous == null || previous.active();
      if (isActive
          && department.parentCode() != null
          && !active.getOrDefault(department.parentCode(), false)) {
        throw new OrganizationSnapshotValidator.InvalidSnapshot();
      }
      ids.put(department.code(), id);
      active.put(department.code(), isActive);
    }
    return new DepartmentPlan(Map.copyOf(ids), Map.copyOf(active));
  }

  private static void validateAffiliations(
      List<Employee> employees, Map<String, Boolean> activeDepartments) {
    for (var employee : employees) {
      if (!employee.active() || employee.departmentCodes() == null) continue;
      for (var departmentCode : employee.departmentCodes()) {
        if (!activeDepartments.getOrDefault(departmentCode, false)) {
          throw new OrganizationSnapshotValidator.InvalidSnapshot();
        }
      }
    }
  }

  private static String stableDepartmentId(String sourceCode) {
    return UUID.nameUUIDFromBytes(
            ("attendance-source-department:" + sourceCode).getBytes(StandardCharsets.UTF_8))
        .toString();
  }

  private static OrganizationSyncResult result(
      String outcome,
      int employees,
      int departments,
      int deactivated,
      int reactivated,
      int addedMemberships,
      int removedMemberships,
      int scopesGranted,
      int scopesRevoked) {
    return new OrganizationSyncResult(
        outcome,
        employees,
        departments,
        deactivated,
        reactivated,
        addedMemberships,
        removedMemberships,
        scopesGranted,
        scopesRevoked);
  }

  private record DepartmentPlan(Map<String, String> idsByCode, Map<String, Boolean> activeByCode) {}
}
