package jp.example.attendance.organization;

import java.util.List;

/** A complete, normalized employee and department snapshot supplied by an input adapter. */
public record OrganizationSnapshot(
    boolean complete, List<Department> departments, List<Employee> employees) {
  public OrganizationSnapshot {
    departments = List.copyOf(departments);
    employees = List.copyOf(employees);
  }

  public record Department(String code, String name, String parentCode, Boolean active) {}

  /** A null departmentCodes value means unknown; an empty list means no affiliations. */
  public record Employee(
      String code,
      String displayName,
      boolean active,
      boolean positionCodePresent,
      String positionCode,
      List<String> departmentCodes,
      String sourceEmail) {
    public Employee {
      departmentCodes = departmentCodes == null ? null : List.copyOf(departmentCodes);
    }

    public Employee(
        String code,
        String displayName,
        boolean active,
        boolean positionCodePresent,
        String positionCode,
        List<String> departmentCodes) {
      this(code, displayName, active, positionCodePresent, positionCode, departmentCodes, null);
    }
  }
}
