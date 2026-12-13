package jp.example.attendance.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class OrganizationSnapshotValidatorTest {
  @Test
  void distinguishesUnknownAffiliationsFromAnExplicitEmptyAssignment() {
    var unknown = employee("UNKNOWN", null);
    var unassigned = employee("UNASSIGNED", List.of());
    var snapshot = snapshot(List.of(unknown, unassigned));

    assertThat(OrganizationSnapshotValidator.validateAndOrder(snapshot))
        .extracting(OrganizationSnapshot.Department::code)
        .containsExactly("ROOT", "CHILD");
    assertThat(unknown.departmentCodes()).isNull();
    assertThat(unassigned.departmentCodes()).isEmpty();
  }

  @Test
  void rejectsIncompleteSnapshotsAndMissingRoleFields() {
    assertThatThrownBy(
            () ->
                OrganizationSnapshotValidator.validateAndOrder(
                    new OrganizationSnapshot(
                        false, departments(), List.of(employee("A", List.of())))))
        .isInstanceOf(OrganizationSnapshotValidator.InvalidSnapshot.class);

    var missingRole = new OrganizationSnapshot.Employee("A", "架空社員", true, false, null, List.of());
    assertThatThrownBy(
            () -> OrganizationSnapshotValidator.validateAndOrder(snapshot(List.of(missingRole))))
        .isInstanceOf(OrganizationSnapshotValidator.InvalidSnapshot.class);
  }

  @Test
  void rejectsDuplicateCodesUnknownAffiliationsAndDepartmentCycles() {
    var duplicate = employee("A", List.of());
    assertInvalid(snapshot(List.of(duplicate, duplicate)));
    assertInvalid(snapshot(List.of(employee("A", List.of("MISSING")))));

    var cycle =
        new OrganizationSnapshot(
            true,
            List.of(
                new OrganizationSnapshot.Department("A", "部署A", "B", true),
                new OrganizationSnapshot.Department("B", "部署B", "A", true)),
            List.of(employee("A-EMP", List.of())));
    assertInvalid(cycle);
  }

  private static void assertInvalid(OrganizationSnapshot snapshot) {
    assertThatThrownBy(() -> OrganizationSnapshotValidator.validateAndOrder(snapshot))
        .isInstanceOf(OrganizationSnapshotValidator.InvalidSnapshot.class);
  }

  private static OrganizationSnapshot snapshot(List<OrganizationSnapshot.Employee> employees) {
    return new OrganizationSnapshot(true, departments(), employees);
  }

  private static List<OrganizationSnapshot.Department> departments() {
    return List.of(
        new OrganizationSnapshot.Department("ROOT", "親部署", null, true),
        new OrganizationSnapshot.Department("CHILD", "子部署", "ROOT", true));
  }

  private static OrganizationSnapshot.Employee employee(String code, List<String> departments) {
    return new OrganizationSnapshot.Employee(code, "架空社員", true, true, null, departments);
  }
}
