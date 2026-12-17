package jp.example.attendance.organization;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Supplies only fictional normalized response data for the development synchronization flow. */
@Component
@Profile("dev | public-demo")
class DemoOrganizationSnapshotSource implements OrganizationSnapshotSource {
  private final FictionalZacOrganizationSnapshotAdapter adapter;
  private final boolean browserSample;

  DemoOrganizationSnapshotSource(
      FictionalZacOrganizationSnapshotAdapter adapter,
      @Value("${attendance.demo.browser-sample:false}") boolean browserSample) {
    this.adapter = adapter;
    this.browserSample = browserSample;
  }

  @Override
  public OrganizationSnapshot snapshot() {
    var departments =
        List.of(
            department("FICTIONAL-COMPANY", "全社", null),
            department("FICTIONAL-SALES-HQ", "営業本部", "FICTIONAL-COMPANY"),
            department("FICTIONAL-TECH-HQ", "技術本部", "FICTIONAL-COMPANY"),
            department("FICTIONAL-CORPORATE-SALES", "法人営業部", "FICTIONAL-SALES-HQ"),
            department("FICTIONAL-SALES-PLANNING", "営業企画部", "FICTIONAL-SALES-HQ"),
            department("FICTIONAL-SALES-EAST", "東日本営業課", "FICTIONAL-CORPORATE-SALES"),
            department("FICTIONAL-SALES-WEST", "西日本営業課", "FICTIONAL-CORPORATE-SALES"),
            department("FICTIONAL-DEVELOPMENT", "開発部", "FICTIONAL-TECH-HQ"),
            department("FICTIONAL-QUALITY", "品質保証部", "FICTIONAL-TECH-HQ"),
            department("FICTIONAL-APP-DEVELOPMENT", "アプリ開発課", "FICTIONAL-DEVELOPMENT"),
            department("FICTIONAL-PLATFORM-DEVELOPMENT", "基盤開発課", "FICTIONAL-DEVELOPMENT"));
    var employees =
        new ArrayList<>(
            List.of(
                employee("DEMO-001", "社員A", "STAFF", List.of("FICTIONAL-SALES-EAST")),
                employee("DEMO-002", "社員B", "STAFF", List.of("FICTIONAL-PLATFORM-DEVELOPMENT")),
                employee("DEMO-003", "閲覧テスト利用者", null, List.of()),
                employee(
                    "DEMO-004", "法人営業部長", "DEPARTMENT_HEAD", List.of("FICTIONAL-CORPORATE-SALES")),
                employee("DEMO-005", "管理者", "STAFF", List.of("FICTIONAL-TECH-HQ")),
                employee("DEMO-006", "閲覧範囲付き管理者", "TEAM_LEAD", List.of()),
                employee("DEMO-007", "部署未割当社員", "STAFF", List.of()),
                employee("DEMO-008", "社員C", "STAFF", List.of("FICTIONAL-SALES-WEST")),
                employee(
                    "DEMO-009",
                    "社員D",
                    "STAFF",
                    List.of(
                        "FICTIONAL-SALES-PLANNING",
                        "FICTIONAL-CORPORATE-SALES",
                        "FICTIONAL-QUALITY")),
                employee("DEMO-010", "同期サンプル社員", "STAFF", List.of("FICTIONAL-APP-DEVELOPMENT")),
                employee(
                    "DEMO-011",
                    "架空の新入社員",
                    "STAFF",
                    List.of("FICTIONAL-APP-DEVELOPMENT"),
                    "new.hire@example.invalid"),
                employee("DEMO-012", "技術本部長", "DIVISION_HEAD", List.of("FICTIONAL-TECH-HQ")),
                employee("DEMO-013", "東日本営業課長", "SECTION_HEAD", List.of("FICTIONAL-SALES-EAST")),
                employee("DEMO-014", "主任", "TEAM_LEAD", List.of("FICTIONAL-APP-DEVELOPMENT"))));
    if (browserSample) {
      for (int number = 15; number <= 20; number++) {
        char suffix = (char) ('A' + number - 15);
        employees.add(
            employee(
                "DEMO-0" + number, "品質保証メンバー" + suffix, "STAFF", List.of("FICTIONAL-QUALITY")));
      }
    }
    return adapter.adapt(
        new FictionalZacOrganizationSnapshotAdapter.Response(true, departments, employees));
  }

  private static FictionalZacOrganizationSnapshotAdapter.DepartmentRow department(
      String code, String name, String parentCode) {
    return new FictionalZacOrganizationSnapshotAdapter.DepartmentRow(
        code, name, true, parentCode, true);
  }

  private static FictionalZacOrganizationSnapshotAdapter.EmployeeRow employee(
      String code, String name, String positionCode, List<String> affiliations) {
    return employee(code, name, positionCode, affiliations, null);
  }

  private static FictionalZacOrganizationSnapshotAdapter.EmployeeRow employee(
      String code, String name, String positionCode, List<String> affiliations, String email) {
    return new FictionalZacOrganizationSnapshotAdapter.EmployeeRow(
        code, name, true, true, null, true, positionCode, affiliations, true, email);
  }
}
