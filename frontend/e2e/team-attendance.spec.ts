import { expect, test, normalLink, resultTime } from "./support";

test("manager sees parent and descendant members once, and can change the attendance date", async ({
  page,
  activeQr,
}) => {
  await page.goto(normalLink);
  await page.getByRole("button", { name: "法人営業部長", exact: true }).click();
  await expect(page.locator(".identity strong")).toHaveText("法人営業部長");
  const team = page.getByRole("button", { name: "出欠管理" });
  await expect(team).toBeVisible();

  await page.goto(activeQr.link);
  await expect(page.getByText("出社を記録しました")).toBeVisible();
  const ownTime = (await resultTime(page).getAttribute("datetime"))!;
  await page.setViewportSize({ width: 320, height: 640 });
  await team.click();
  const members = page.getByRole("list", { name: "担当メンバーの出勤状況" });
  await expect(members.getByRole("listitem")).toHaveCount(5);
  await expect(members.getByText("社員A", { exact: true })).toBeVisible();
  const westMember = members.getByRole("listitem").filter({ hasText: "社員C" });
  await expect(westMember).toHaveCount(1);
  await expect(westMember).toContainText("西日本営業課");
  await expect(
    members.getByText("法人営業部長", { exact: true }),
  ).toBeVisible();
  await expect(
    members.getByText("東日本営業課長", { exact: true }),
  ).toBeVisible();
  await expect(members.getByText("東日本営業課", { exact: true })).toHaveCount(
    2,
  );
  await expect(members.getByText("社員B", { exact: true })).toHaveCount(0);
  await expect(members.getByText("技術本部")).toHaveCount(0);
  const multiple = members.getByRole("listitem").filter({ hasText: "社員D" });
  await expect(multiple).toHaveCount(1);
  await expect(multiple).toContainText("法人営業部");
  await expect(multiple).not.toContainText("営業企画部");
  await expect(multiple).not.toContainText("品質保証部");
  await expect(members.locator("time[datetime='" + ownTime + "']")).toHaveCount(
    1,
  );

  await page.getByLabel("対象日").fill("2020-01-01");
  await expect(members.getByText("未打刻", { exact: true })).toHaveCount(5);
  await expect(members.locator("time")).toHaveCount(0);
  await expect(page.getByText("5人中0人が打刻済み")).toBeVisible();
  await page.getByRole("button", { name: "今日", exact: true }).click();
  await expect(members.locator("time[datetime='" + ownTime + "']")).toHaveCount(
    1,
  );
  await expect(page.getByText(/5人中[1-5]人が打刻済み/)).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(320);
});

test("東日本営業課長は担当課の社員だけを閲覧できる", async ({ page }) => {
  await page.goto(normalLink);
  await page
    .getByRole("button", { name: "東日本営業課長", exact: true })
    .click();
  const team = page.getByRole("button", { name: "出欠管理" });
  await expect(team).toBeVisible();
  await team.click();

  const members = page.getByRole("list", { name: "担当メンバーの出勤状況" });
  await expect(members.getByText("社員A", { exact: true })).toBeVisible();
  await expect(
    members.getByText("東日本営業課長", { exact: true }),
  ).toBeVisible();
  await expect(members.getByText("社員C", { exact: true })).toHaveCount(0);
  await expect(members.getByText("社員B", { exact: true })).toHaveCount(0);
  await expect(members.getByText("技術本部")).toHaveCount(0);
});

test("技術本部長は技術系の子孫部署を見て、主任には役職閲覧権限がない", async ({
  page,
}) => {
  await page.goto(normalLink);
  await page.getByRole("button", { name: "技術本部長", exact: true }).click();
  const team = page.getByRole("button", { name: "出欠管理" });
  await expect(team).toBeVisible();
  await team.click();

  const members = page.getByRole("list", { name: "担当メンバーの出勤状況" });
  await expect(members.getByText("社員B", { exact: true })).toBeVisible();
  await expect(members.getByText("技術本部長", { exact: true })).toBeVisible();
  await expect(members.getByText("主任", { exact: true })).toBeVisible();
  await expect(members.getByText("社員A", { exact: true })).toHaveCount(0);
  await expect(members.getByText("社員C", { exact: true })).toHaveCount(0);

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "主任", exact: true }).click();
  await expect(page.getByRole("button", { name: "出欠管理" })).toHaveCount(0);
  const response = await page.request.get("/api/v1/team-attendance", {
    headers: { "X-Demo-Employee": "team-lead" },
  });
  expect(response.status()).toBe(403);
});

test("only an explicitly assigned scope reveals the team screen, even for administrators", async ({
  page,
}) => {
  await page.goto(normalLink);
  const signOut = page.getByRole("button", { name: "社員を切り替える" });
  const team = page.getByRole("button", { name: "出欠管理" });
  for (const [name, employee, administrator] of [
    ["管理者", "admin", true],
    ["部署未割当社員", "unassigned", false],
    ["社員A", "a", false],
  ] as const) {
    await page.getByRole("button", { name, exact: true }).click();
    await expect(page.locator(".identity strong")).toHaveText(name);
    const headers = { "X-Demo-Employee": employee };
    const response = await page.request.get("/api/v1/me", { headers });
    expect(response.status()).toBe(200);
    expect(await response.json()).toMatchObject({
      administrator,
      canViewTeamAttendance: false,
    });
    expect(
      (await page.request.get("/api/v1/team-attendance", { headers })).status(),
    ).toBe(403);
    await expect(team).toHaveCount(0);
    await signOut.click();
  }

  await page
    .getByRole("button", { name: "閲覧範囲付き管理者", exact: true })
    .click();
  await team.click();
  const members = page.getByRole("list", { name: "担当メンバーの出勤状況" });
  await expect(members.getByRole("listitem")).toHaveCount(1);
  await expect(members.getByText("社員C", { exact: true })).toHaveCount(0);
  await expect(members.getByText("社員D", { exact: true })).toBeVisible();
  await expect(members.getByText("社員A", { exact: true })).toHaveCount(0);
  await expect(members.getByText("社員B", { exact: true })).toHaveCount(0);
  await expect(members.getByText("営業本部")).toHaveCount(0);
  await expect(members.getByText("技術本部")).toHaveCount(0);
});
