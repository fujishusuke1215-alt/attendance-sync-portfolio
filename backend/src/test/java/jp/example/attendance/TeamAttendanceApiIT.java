package jp.example.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TeamAttendanceApiIT extends PostgresApiTestSupport {
  @Test
  void distinguishesAdministrativeRolesFromAttendanceAssignments() throws Exception {
    clock.set("2028-06-15T01:00:00Z");
    String team = "/api/v1/team-attendance";
    assertUnauthorized(send("/api/v1/me", null, null));
    assertUnauthorized(send(team, null, null));

    assertProfile(EMPLOYEE_A, false, false);
    assertProfile(ADMIN, true, false);
    assertProfile(UNASSIGNED_MANAGER, false, false);
    assertProfile(MANAGER, false, true);
    assertProfile(SCOPED_ADMIN, true, true);
    assertProfile(DIVISION_HEAD, false, true);
    assertProfile(TEAM_LEAD, false, false);
    for (var employee :
        List.of(EMPLOYEE_A, EMPLOYEE_B, ADMIN, UNASSIGNED_MANAGER, OBSERVER, TEAM_LEAD)) {
      assertProblem(send(team, employee, null), 403, "access_denied");
    }

    var scopedResponse = send(team, SCOPED_ADMIN, null);
    assertThat(scopedResponse.statusCode()).isEqualTo(200);
    var scoped = membersOf(scopedResponse);
    assertThat(scoped)
        .extracting(member -> member.path("displayName").stringValue())
        .containsExactlyInAnyOrder("社員D");
    var d =
        scoped.stream()
            .filter(member -> "社員D".equals(member.path("displayName").stringValue()))
            .findFirst()
            .orElseThrow();
    assertThat(d.path("departments").size()).isEqualTo(1);
    assertThat(d.path("departments").get(0).stringValue()).isEqualTo("品質保証部");
  }

  @Test
  void technicalDivisionHeadSeesOnlyItsDescendantsWhileTeamLeadGetsNoAutomaticScope()
      throws Exception {
    String team = "/api/v1/team-attendance";
    var technical = send(team, DIVISION_HEAD, null);
    assertThat(technical.statusCode()).isEqualTo(200);
    var names =
        membersOf(technical).stream()
            .map(member -> member.path("displayName").stringValue())
            .toList();
    assertThat(names).contains("社員B", "技術本部長", "主任");
    assertThat(names).doesNotContain("社員A", "社員C", "法人営業部長", "東日本営業課長");
    assertProblem(send(team, TEAM_LEAD, null), 403, "access_denied");
  }

  @Test
  void expandsParentScopeDeduplicatesMembersAndAppliesTheRequestedDate() throws Exception {
    clock.set("2028-06-18T01:22:33Z");
    String issuedQr = qrBody(issueQrToken());
    assertThat(send(BASE, EMPLOYEE_A, issuedQr).statusCode()).isEqualTo(201);
    assertThat(send(BASE, EMPLOYEE_B, issuedQr).statusCode()).isEqualTo(201);
    String team = "/api/v1/team-attendance";

    var response = send(team + "?date=2028-06-18&departmentId=operations", MANAGER, null);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("date").stringValue()).isEqualTo("2028-06-18");
    var visible = membersOf(response);
    assertThat(visible)
        .extracting(member -> member.path("displayName").stringValue())
        .containsExactlyInAnyOrder("法人営業部長", "社員A", "社員C", "社員D", "東日本営業課長");

    var checked =
        visible.stream()
            .filter(member -> "社員A".equals(member.path("displayName").stringValue()))
            .findFirst()
            .orElseThrow();
    assertThat(checked.path("status").stringValue()).isEqualTo("checked_in");
    assertThat(checked.path("checkedAt").stringValue()).isEqualTo("2028-06-18T01:22:33Z");

    var grandchild =
        visible.stream()
            .filter(member -> "社員C".equals(member.path("displayName").stringValue()))
            .findFirst()
            .orElseThrow();
    assertThat(grandchild.path("departments").get(0).stringValue()).isEqualTo("西日本営業課");

    var d =
        visible.stream()
            .filter(member -> "社員D".equals(member.path("displayName").stringValue()))
            .findFirst()
            .orElseThrow();
    var affiliations = new ArrayList<String>();
    d.path("departments").forEach(dept -> affiliations.add(dept.stringValue()));
    assertThat(affiliations).containsExactly("法人営業部");
    assertThat(d.path("status").stringValue()).isEqualTo("not_yet");
    assertThat(d.path("checkedAt").isNull()).isTrue();

    var yesterday = send(team + "?date=2028-06-17", MANAGER, null);
    assertThat(yesterday.statusCode()).isEqualTo(200);
    assertThat(membersOf(yesterday))
        .allSatisfy(
            member -> {
              assertThat(member.path("status").stringValue()).isEqualTo("not_yet");
              assertThat(member.path("checkedAt").isNull()).isTrue();
            });
  }

  @Test
  void validatesAttendanceDatesAgainstTodayInJapan() throws Exception {
    clock.set("2028-06-19T15:00:00Z");
    String team = "/api/v1/team-attendance";
    var response = send(team, MANAGER, null);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("date").stringValue()).isEqualTo("2028-06-20");
    for (var invalid :
        List.of(
            "",
            "2028-6-20",
            "2028-02-30",
            "0000-01-01",
            "2028-06-21",
            "2028-06-19&date=2028-06-20")) {
      assertProblem(send(team + "?date=" + invalid, MANAGER, null), 400, "invalid_date");
    }
  }
}
