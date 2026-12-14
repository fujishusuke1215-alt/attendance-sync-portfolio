package jp.example.attendance.organization;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jp.example.attendance.web.AttendanceDates;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Adapts a fictional, normalized ZAC response without connecting to ZAC. */
@Component
@Profile("dev | public-demo")
public final class FictionalZacOrganizationSnapshotAdapter {
  private static final int MAX_DEPARTMENT_LEVELS = 6;
  private static final String UNASSIGNED_NAME_SUFFIX = " / 未割当";

  private final Clock clock;

  public FictionalZacOrganizationSnapshotAdapter(Clock clock) {
    this.clock = clock;
  }

  public OrganizationSnapshot adapt(Response response) {
    if (response == null
        || !response.complete()
        || response.departments() == null
        || response.employees() == null
        || response.departments().stream().anyMatch(department -> department == null)
        || response.employees().stream().anyMatch(employee -> employee == null)) {
      return incomplete();
    }

    var departmentRows = new ArrayList<DepartmentRow>();
    var departmentsByCode = new HashMap<String, DepartmentRow>();
    for (var row : response.departments()) {
      String code = text(row.code());
      String name = text(row.name());
      String parentCode = text(row.parentCode());
      if (code == null || name == null || !row.parentCodeFieldPresent()) return incomplete();
      var normalized = new DepartmentRow(code, name, true, parentCode, row.active());
      if (departmentsByCode.putIfAbsent(code, normalized) != null) return incomplete();
      departmentRows.add(normalized);
    }

    for (var department : departmentRows) {
      if (departmentPath(department.code(), departmentsByCode) == null) return incomplete();
    }

    var unassignedDepartments = new ArrayList<DepartmentRow>();
    for (var department : departmentRows) {
      if (department.parentCode() != null) continue;
      String unassignedCode = unassignedDepartmentCode(department.code());
      if (departmentsByCode.containsKey(unassignedCode)) return incomplete();
      var unassigned =
          new DepartmentRow(
              unassignedCode,
              department.name() + UNASSIGNED_NAME_SUFFIX,
              true,
              department.code(),
              department.active());
      departmentsByCode.put(unassignedCode, unassigned);
      unassignedDepartments.add(unassigned);
    }

    var allDepartmentRows = new ArrayList<>(departmentRows);
    allDepartmentRows.addAll(unassignedDepartments);
    var departments =
        allDepartmentRows.stream()
            .map(
                department ->
                    new OrganizationSnapshot.Department(
                        department.code(),
                        department.name(),
                        department.parentCode(),
                        department.active()))
            .toList();
    var employees = new ArrayList<OrganizationSnapshot.Employee>();
    LocalDate todayInJapan = AttendanceDates.today(clock);
    for (var row : response.employees()) {
      if (row.validity() == null || !row.retirementDateFieldPresent()) return incomplete();
      String code = text(row.code());
      if (code == null) return incomplete();
      String displayName = text(row.displayName());
      if (displayName == null) displayName = code;
      boolean active =
          row.validity()
              && (row.retirementDate() == null || row.retirementDate().isAfter(todayInJapan));
      employees.add(
          new OrganizationSnapshot.Employee(
              code,
              displayName,
              active,
              row.positionCodeFieldPresent(),
              text(row.positionCode()),
              departmentCodes(row.affiliationCodes(), departmentsByCode),
              row.emailFieldPresent()
                  ? jp.example.attendance.identity.CorporateEmail.normalize(row.email())
                  : null));
    }
    return new OrganizationSnapshot(true, departments, employees);
  }

  private static List<String> departmentCodes(
      List<String> affiliationCodes, Map<String, DepartmentRow> departmentsByCode) {
    if (affiliationCodes == null) return null;
    if (affiliationCodes.isEmpty()) return List.of();

    var resolved = new ArrayList<String>();
    for (String affiliationCode : affiliationCodes) {
      String code = text(affiliationCode);
      List<DepartmentRow> path = code == null ? null : departmentPath(code, departmentsByCode);
      if (path == null
          || path.stream().anyMatch(department -> Boolean.FALSE.equals(department.active()))) {
        // Like the source normalizer, an unresolvable affiliation is unknown, not an empty list.
        return null;
      }
      resolved.add(path.size() == 1 ? unassignedDepartmentCode(code) : code);
    }
    return List.copyOf(resolved);
  }

  private static List<DepartmentRow> departmentPath(
      String leafCode, Map<String, DepartmentRow> departmentsByCode) {
    var path = new ArrayList<DepartmentRow>();
    var visited = new HashSet<String>();
    String currentCode = leafCode;
    while (currentCode != null) {
      if (!visited.add(currentCode) || path.size() == MAX_DEPARTMENT_LEVELS) return null;
      DepartmentRow row = departmentsByCode.get(currentCode);
      if (row == null) return null;
      path.add(row);
      currentCode = row.parentCode();
    }
    return path;
  }

  private static OrganizationSnapshot incomplete() {
    return new OrganizationSnapshot(false, List.of(), List.of());
  }

  private static String unassignedDepartmentCode(String rootCode) {
    return UUID.nameUUIDFromBytes(
            ("attendance-unassigned-department:" + rootCode).getBytes(StandardCharsets.UTF_8))
        .toString();
  }

  private static String text(String value) {
    if (value == null) return null;
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  /** A fictional normalized response, not a verified ZAC HTTP payload schema. */
  public record Response(
      boolean complete, List<DepartmentRow> departments, List<EmployeeRow> employees) {
    public Response {
      departments = departments == null ? null : List.copyOf(departments);
      employees = employees == null ? null : List.copyOf(employees);
    }
  }

  /** A missing parent field is distinct from an explicitly root-level department. */
  public record DepartmentRow(
      String code,
      String name,
      boolean parentCodeFieldPresent,
      String parentCode,
      Boolean active) {}

  /** Null affiliation codes are unknown; an empty list is an explicit no-affiliation result. */
  public record EmployeeRow(
      String code,
      String displayName,
      Boolean validity,
      boolean retirementDateFieldPresent,
      LocalDate retirementDate,
      boolean positionCodeFieldPresent,
      String positionCode,
      List<String> affiliationCodes,
      boolean emailFieldPresent,
      String email) {
    public EmployeeRow {
      affiliationCodes = affiliationCodes == null ? null : List.copyOf(affiliationCodes);
    }

    public EmployeeRow(
        String code,
        String displayName,
        Boolean validity,
        boolean retirementDateFieldPresent,
        LocalDate retirementDate,
        boolean positionCodeFieldPresent,
        String positionCode,
        List<String> affiliationCodes) {
      this(
          code,
          displayName,
          validity,
          retirementDateFieldPresent,
          retirementDate,
          positionCodeFieldPresent,
          positionCode,
          affiliationCodes,
          false,
          null);
    }
  }
}
