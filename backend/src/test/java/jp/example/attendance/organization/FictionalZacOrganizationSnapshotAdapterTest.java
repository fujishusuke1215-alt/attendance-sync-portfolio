package jp.example.attendance.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import jp.example.attendance.organization.FictionalZacOrganizationSnapshotAdapter.DepartmentRow;
import jp.example.attendance.organization.FictionalZacOrganizationSnapshotAdapter.EmployeeRow;
import jp.example.attendance.organization.FictionalZacOrganizationSnapshotAdapter.Response;
import org.junit.jupiter.api.Test;

class FictionalZacOrganizationSnapshotAdapterTest {
  private static final Clock JST_MIDNIGHT =
      Clock.fixed(Instant.parse("2026-03-31T15:00:00Z"), ZoneOffset.UTC);

  private final FictionalZacOrganizationSnapshotAdapter adapter =
      new FictionalZacOrganizationSnapshotAdapter(JST_MIDNIGHT);

  @Test
  void mapsDepartmentHierarchyAndMultipleAffiliationLeaves() {
    var snapshot =
        adapter.adapt(
            response(employeeWithRole("EMP-A", List.of("TEAM-A", "TEAM-B"), "TEAM_LEAD")));

    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.departments())
        .extracting(OrganizationSnapshot.Department::code)
        .contains("ROOT", "TEAM-A", "TEAM-B");
    assertThat(snapshot.departments()).hasSize(4);
    assertThat(snapshot.departments().get(1).parentCode()).isEqualTo("ROOT");
    assertThat(snapshot.employees().getFirst().departmentCodes())
        .containsExactly("TEAM-A", "TEAM-B");
    assertThat(snapshot.employees().getFirst().positionCode()).isEqualTo("TEAM_LEAD");
    OrganizationSnapshotValidator.validateAndOrder(snapshot);
  }

  @Test
  void mapsRootOnlyAffiliationToAStableUnassignedDepartmentAlongsideConcreteAffiliation() {
    var rootOnly = adapter.adapt(response(employeeWithRole("EMP-ROOT", List.of("ROOT"), null)));
    var unassigned =
        rootOnly.departments().stream()
            .filter(department -> department.name().endsWith(" / 未割当"))
            .findFirst()
            .orElseThrow();

    assertThat(unassigned.parentCode()).isEqualTo("ROOT");
    assertThat(rootOnly.employees().getFirst().departmentCodes())
        .containsExactly(unassigned.code());

    var combined =
        adapter.adapt(response(employeeWithRole("EMP-BOTH", List.of("ROOT", "TEAM-A"), null)));
    var repeated = adapter.adapt(response(employeeWithRole("EMP-ROOT", List.of("ROOT"), null)));

    assertThat(combined.employees().getFirst().departmentCodes())
        .containsExactly(unassigned.code(), "TEAM-A");
    assertThat(
            repeated.departments().stream()
                .filter(department -> department.name().endsWith(" / 未割当"))
                .findFirst()
                .orElseThrow()
                .code())
        .isEqualTo(unassigned.code());
    OrganizationSnapshotValidator.validateAndOrder(combined);
  }

  @Test
  void preservesTheDifferenceBetweenMissingEmptyAndUnresolvableAffiliations() {
    var snapshot =
        adapter.adapt(
            response(
                employeeWithRole("EMP-MISSING", null, null),
                employeeWithRole("EMP-EMPTY", List.of(), null),
                employeeWithRole("EMP-UNKNOWN", List.of("NO-SUCH-DEPARTMENT"), null)));

    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.employees().get(0).departmentCodes()).isNull();
    assertThat(snapshot.employees().get(1).departmentCodes()).isEmpty();
    assertThat(snapshot.employees().get(2).departmentCodes()).isNull();
    OrganizationSnapshotValidator.validateAndOrder(snapshot);
  }

  @Test
  void treatsIncompleteOrUnusableDepartmentResponsesAsRejectedSnapshots() {
    var completeResponse = response(employeeWithRole("EMP-A", List.of("TEAM-A"), null));
    var incomplete =
        new Response(false, completeResponse.departments(), completeResponse.employees());
    var missingEmployees = new Response(true, completeResponse.departments(), null);
    var missingRootParentField =
        new Response(
            true,
            List.of(new DepartmentRow("ROOT", "親部署", false, null, true)),
            completeResponse.employees());
    var unknownParent =
        new Response(
            true,
            List.of(new DepartmentRow("TEAM-A", "チームA", true, "MISSING", true)),
            completeResponse.employees());

    for (var response :
        List.of(incomplete, missingEmployees, missingRootParentField, unknownParent)) {
      var snapshot = adapter.adapt(response);
      assertThat(snapshot.complete()).isFalse();
      assertThatThrownBy(() -> OrganizationSnapshotValidator.validateAndOrder(snapshot))
          .isInstanceOf(OrganizationSnapshotValidator.InvalidSnapshot.class);
    }

    var missingValidity =
        response(new EmployeeRow("EMP-A", "社員A", null, true, null, true, null, List.of()));
    assertThat(adapter.adapt(missingValidity).complete()).isFalse();

    var missingRetirementDateField =
        response(new EmployeeRow("EMP-A", "社員A", true, false, null, true, null, List.of()));
    assertThat(adapter.adapt(missingRetirementDateField).complete()).isFalse();
  }

  @Test
  void derivesActiveStateFromValidityAndRetirementDateInJapan() {
    var snapshot =
        adapter.adapt(
            response(
                employeeWithRetirementDate("EMP-NO-DATE", List.of(), true, null),
                employeeWithRetirementDate("EMP-PAST", List.of(), true, LocalDate.of(2026, 3, 31)),
                employeeWithRetirementDate("EMP-TODAY", List.of(), true, LocalDate.of(2026, 4, 1)),
                employeeWithRetirementDate("EMP-FUTURE", List.of(), true, LocalDate.of(2026, 4, 2)),
                employeeWithRetirementDate(
                    "EMP-INVALID", List.of(), false, LocalDate.of(2026, 4, 2))));

    assertThat(snapshot.employees())
        .extracting(OrganizationSnapshot.Employee::active)
        .containsExactly(true, false, false, true, false);
  }

  @Test
  void preservesRoleFieldPresenceAndDoesNotInferDepartmentInactivity() {
    var explicitNullRole =
        adapter.adapt(response(employeeWithRole("EMP-NULL-ROLE", List.of("TEAM-A"), null)));
    assertThat(explicitNullRole.employees().getFirst().positionCodePresent()).isTrue();
    assertThat(explicitNullRole.employees().getFirst().positionCode()).isNull();
    OrganizationSnapshotValidator.validateAndOrder(explicitNullRole);

    var response =
        new Response(
            true,
            List.of(
                new DepartmentRow("ROOT", "親部署", true, null, null),
                new DepartmentRow("TEAM-A", "チームA", true, "ROOT", true)),
            List.of(
                employeeWithRole("EMP-NULL-ROLE", List.of("TEAM-A"), null),
                new EmployeeRow(
                    "EMP-MISSING-ROLE", "社員B", true, true, null, false, null, List.of())));
    var snapshot = adapter.adapt(response);

    assertThat(snapshot.departments().getFirst().active()).isNull();
    assertThat(snapshot.employees().get(0).positionCodePresent()).isTrue();
    assertThat(snapshot.employees().get(0).positionCode()).isNull();
    assertThat(snapshot.employees().get(1).positionCodePresent()).isFalse();
    assertThatThrownBy(() -> OrganizationSnapshotValidator.validateAndOrder(snapshot))
        .isInstanceOf(OrganizationSnapshotValidator.InvalidSnapshot.class);
  }

  @Test
  void normalizesOnlyPresentCorporateEmailAndKeepsMissingEmailUnmatched() {
    var response =
        response(
            new EmployeeRow(
                "EMP-EMAIL",
                "架空社員",
                true,
                true,
                null,
                true,
                null,
                List.of("TEAM-A"),
                true,
                "  New.Hire@Example.invalid "),
            employeeWithRole("EMP-NO-EMAIL", List.of("TEAM-B"), null));

    var snapshot = adapter.adapt(response);

    assertThat(snapshot.employees().getFirst().sourceEmail()).isEqualTo("new.hire@example.invalid");
    assertThat(snapshot.employees().get(1).sourceEmail()).isNull();
  }

  private static Response response(EmployeeRow... employees) {
    return new Response(
        true,
        List.of(
            new DepartmentRow("ROOT", "親部署", true, null, true),
            new DepartmentRow("TEAM-A", "チームA", true, "ROOT", true),
            new DepartmentRow("TEAM-B", "チームB", true, "ROOT", true)),
        List.of(employees));
  }

  private static EmployeeRow employeeWithRole(
      String code, List<String> affiliations, String roleCode) {
    return new EmployeeRow(code, "架空社員", true, true, null, true, roleCode, affiliations);
  }

  private static EmployeeRow employeeWithRetirementDate(
      String code, List<String> affiliations, boolean validity, LocalDate retirementDate) {
    return new EmployeeRow(code, "架空社員", validity, true, retirementDate, true, null, affiliations);
  }
}
