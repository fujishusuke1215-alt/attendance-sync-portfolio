package jp.example.attendance.organization;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jp.example.attendance.organization.OrganizationSnapshot.Department;
import jp.example.attendance.organization.OrganizationSnapshot.Employee;

final class OrganizationSnapshotValidator {
  private OrganizationSnapshotValidator() {}

  static List<Department> validateAndOrder(OrganizationSnapshot snapshot) {
    if (snapshot == null
        || !snapshot.complete()
        || snapshot.departments().isEmpty()
        || snapshot.employees().isEmpty()) {
      throw new InvalidSnapshot();
    }

    var departments = new HashMap<String, Department>();
    for (var department : snapshot.departments()) {
      requireCode(department.code());
      if (!text(department.name())
          || departments.putIfAbsent(department.code(), department) != null) {
        throw new InvalidSnapshot();
      }
      if (department.parentCode() != null && !text(department.parentCode())) {
        throw new InvalidSnapshot();
      }
    }

    var employees = new HashSet<String>();
    for (var employee : snapshot.employees()) {
      validateEmployee(employee, departments, employees);
    }

    var ordered = new ArrayList<Department>();
    var visited = new HashSet<String>();
    var visiting = new HashSet<String>();
    for (var department : snapshot.departments()) {
      visit(department, departments, visited, visiting, ordered);
    }
    return List.copyOf(ordered);
  }

  private static void validateEmployee(
      Employee employee, Map<String, Department> departments, Set<String> employeeCodes) {
    requireCode(employee.code());
    if (!text(employee.displayName())
        || !employeeCodes.add(employee.code())
        || !employee.positionCodePresent()
        || (employee.positionCode() != null && !text(employee.positionCode()))) {
      throw new InvalidSnapshot();
    }
    if (employee.departmentCodes() == null) return;

    var assigned = new HashSet<String>();
    for (var code : employee.departmentCodes()) {
      requireCode(code);
      var department = departments.get(code);
      if (!assigned.add(code) || department == null || Boolean.FALSE.equals(department.active())) {
        throw new InvalidSnapshot();
      }
    }
  }

  private static void visit(
      Department department,
      Map<String, Department> departments,
      Set<String> visited,
      Set<String> visiting,
      List<Department> ordered) {
    if (visited.contains(department.code())) return;
    if (!visiting.add(department.code())) throw new InvalidSnapshot();
    if (department.parentCode() != null) {
      var parent = departments.get(department.parentCode());
      if (parent == null
          || (Boolean.FALSE.equals(parent.active())
              && !Boolean.FALSE.equals(department.active()))) {
        throw new InvalidSnapshot();
      }
      visit(parent, departments, visited, visiting, ordered);
    }
    visiting.remove(department.code());
    visited.add(department.code());
    ordered.add(department);
  }

  private static void requireCode(String value) {
    if (!text(value) || value.length() > 128) throw new InvalidSnapshot();
  }

  private static boolean text(String value) {
    return value != null && !value.isBlank() && value.equals(value.trim());
  }

  static final class InvalidSnapshot extends RuntimeException {
    private static final long serialVersionUID = 1L;

    InvalidSnapshot() {
      super("The fictional organization snapshot is incomplete or invalid.");
    }
  }
}
