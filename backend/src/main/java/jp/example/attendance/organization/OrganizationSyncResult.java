package jp.example.attendance.organization;

/** Aggregate-only result for the development snapshot operation. */
public record OrganizationSyncResult(
    String outcome,
    int employeesProcessed,
    int departmentsProcessed,
    int employeesDeactivated,
    int employeesReactivated,
    int affiliationsAdded,
    int affiliationsRemoved,
    int automaticScopesGranted,
    int automaticScopesRevoked,
    int externalIdentitiesLinked,
    int duplicateCheckInsMerged) {
  public OrganizationSyncResult(
      String outcome,
      int employeesProcessed,
      int departmentsProcessed,
      int employeesDeactivated,
      int employeesReactivated,
      int affiliationsAdded,
      int affiliationsRemoved,
      int automaticScopesGranted,
      int automaticScopesRevoked) {
    this(
        outcome,
        employeesProcessed,
        departmentsProcessed,
        employeesDeactivated,
        employeesReactivated,
        affiliationsAdded,
        affiliationsRemoved,
        automaticScopesGranted,
        automaticScopesRevoked,
        0,
        0);
  }
}
