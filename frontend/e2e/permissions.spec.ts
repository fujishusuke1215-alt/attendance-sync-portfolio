import type { Page } from "@playwright/test";
import { readFile } from "node:fs/promises";
import { tokyoDate } from "../src/calendar";
import {
  chooseDemoAccount,
  expect,
  test,
  origin,
  normalLink,
  runDisposableSql,
} from "./support";

async function signInForPermissions(page: Page, name: string) {
  await page.goto(normalLink);
  await chooseDemoAccount(page, name);
  await expect(page.locator(".identity strong")).toHaveText(name);
}

async function changePermission(
  page: Page,
  operation: string,
  description: string,
) {
  await page.getByRole("button", { name: operation, exact: true }).click();
  const confirm = page.getByRole("group", { name: "変更内容の確認" });
  await expect(confirm).toContainText(description);
  await confirm.getByRole("button", { name: "変更を確定" }).click();
}

test("administrator changes explicit scope, while audit and rejected operations stay administrator-only", async ({
  page,
}) => {
  const adminApi = origin + "/api/v1/admin";
  const employeeB = "00000000-0000-4000-8000-000000000002";
  const assignment =
    adminApi + "/employees/" + employeeB + "/view-grants/service";
  await page.setViewportSize({ width: 320, height: 760 });
  await signInForPermissions(page, "管理者");
  await page.getByRole("button", { name: "権限管理" }).click();
  await page.getByLabel("対象の社員").selectOption({ label: "社員B" });
  await page.getByLabel("対象の部署").selectOption("service");
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(320);
  await changePermission(
    page,
    "閲覧範囲を付与",
    "社員Bの「全社の閲覧範囲」を付与",
  );
  await expect(
    page.getByText("社員Bの「全社の閲覧範囲」を付与しました。"),
  ).toBeVisible();
  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await chooseDemoAccount(page, "社員B");
  await page.getByRole("button", { name: "出欠管理" }).click();
  const roster = page.getByRole("list", { name: "担当メンバーの出勤状況" });
  await expect(roster.getByText("社員C", { exact: true })).toBeVisible();
  await expect(roster.getByText("社員B", { exact: true })).toBeVisible();

  const mutationHeaders = { Origin: origin, "X-Demo-Employee": "b" };
  expect(
    (
      await page.request.delete(assignment, {
        headers: { ...mutationHeaders, Origin: "http://foreign.invalid" },
      })
    ).status(),
  ).toBe(403);
  expect(
    (
      await page.request.delete(assignment, {
        headers: { ...mutationHeaders, "X-Demo-Employee": "admin" },
      })
    ).status(),
  ).toBe(401);
  expect(
    (
      await page.request.delete(assignment, { headers: mutationHeaders })
    ).status(),
  ).toBe(403);
  expect(
    (
      await page.request.get(adminApi + "/permission-audit", {
        headers: mutationHeaders,
      })
    ).status(),
  ).toBe(403);
  await expect(page.getByRole("button", { name: "権限管理" })).toHaveCount(0);

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "権限管理" }).click();
  await page.getByRole("button", { name: "監査記録" }).click();
  const audit = page.getByRole("list", { name: "権限操作の記録" });
  await expect(
    audit.getByRole("listitem").filter({ hasText: "部署の閲覧範囲の付与" }),
  ).toContainText("全社");
  await expect(
    audit.getByRole("listitem").filter({ hasText: "部署の閲覧範囲の解除" }),
  ).toContainText("権限不足で拒否");
  await expect(
    audit.getByRole("listitem").filter({ hasText: "監査記録の閲覧" }),
  ).toContainText("社員B");
  await expect(
    audit
      .getByRole("listitem")
      .filter({ hasText: "部署の閲覧範囲の付与" })
      .locator("time"),
  ).toContainText("JST");
  await page.getByRole("button", { name: "権限の設定" }).click();
  await page.getByLabel("対象の社員").selectOption({ label: "社員B" });
  await page.getByLabel("対象の部署").selectOption("service");
  await changePermission(
    page,
    "閲覧範囲を解除",
    "社員Bの「全社の閲覧範囲」を解除",
  );
  await expect(
    page.getByText("社員Bの「全社の閲覧範囲」を解除しました。"),
  ).toBeVisible();
  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await chooseDemoAccount(page, "社員B");
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
  await expect(page.getByRole("button", { name: "出欠管理" })).toHaveCount(0);
});

test("an inactive department can only be selected to revoke an existing grant", async ({
  page,
}) => {
  await signInForPermissions(page, "管理者");
  await page.getByRole("button", { name: "権限管理" }).click();
  const employee = page.getByLabel("対象の社員");
  const department = page.getByLabel("対象の部署");
  const west = "全社 / 営業本部 / 法人営業部 / 西日本営業課";
  await employee.selectOption({ label: "社員B" });
  await department.selectOption({ label: west });
  await changePermission(page, "閲覧範囲を付与", west);
  await expect(
    page.getByText(/西日本営業課の閲覧範囲」を付与しました/),
  ).toBeVisible();

  runDisposableSql(
    "UPDATE departments SET active = false WHERE id = 'sales_west';",
  );
  await page.getByRole("button", { name: "監査記録" }).click();
  await page.getByRole("button", { name: "権限の設定" }).click();
  await employee.selectOption({ label: "社員A" });
  const westOption = department.locator('option[value="sales_west"]');
  await expect(westOption).toHaveCount(0);
  await employee.selectOption({ label: "社員B" });
  await department.selectOption({ label: west + "（無効・解除のみ）" });
  await changePermission(page, "閲覧範囲を解除", west);
  await expect(
    page.getByText(/無効・解除のみ）の閲覧範囲」を解除しました/),
  ).toBeVisible();
  await expect(westOption).toHaveCount(0);
  await expect(department).toHaveValue("");
  await expect(
    page.getByRole("button", { name: "閲覧範囲を付与" }),
  ).toBeDisabled();
});

test("self-revocation exits permission management and the remaining administrator cannot revoke themselves", async ({
  page,
}) => {
  await signInForPermissions(page, "管理者");
  await page.getByRole("button", { name: "権限管理" }).click();
  await page
    .getByLabel("対象の社員")
    .selectOption({ label: "管理者（役職による閲覧権限なし）（自分）" });
  await changePermission(
    page,
    "管理者権限を解除",
    "管理者（役職による閲覧権限なし）の「管理者権限」を解除",
  );
  await expect(
    page.getByText("自分の管理者権限を解除しました。"),
  ).toBeVisible();
  await expect(page.getByRole("button", { name: "権限管理" })).toHaveCount(0);
  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page
    .getByRole("button", { name: "閲覧範囲付き管理者", exact: true })
    .click();
  await page.getByRole("button", { name: "権限管理" }).click();
  await page
    .getByLabel("対象の社員")
    .selectOption({ label: "閲覧範囲付き管理者（自分）" });
  await changePermission(
    page,
    "管理者権限を解除",
    "閲覧範囲付き管理者の「管理者権限」を解除",
  );
  await expect(page.getByRole("alert")).toContainText(
    "最後の有効な管理者は解除できません",
  );
  await page
    .getByLabel("対象の社員")
    .selectOption({ label: "管理者（役職による閲覧権限なし）" });
  await changePermission(
    page,
    "管理者権限を付与",
    "管理者（役職による閲覧権限なし）の「管理者権限」を付与",
  );
  await expect(
    page.getByText(
      "管理者（役職による閲覧権限なし）の「管理者権限」を付与しました。",
    ),
  ).toBeVisible();
});

test("granting and revoking event organizer access updates both downloads and keeps the manager's scoped tab", async ({
  page,
  browser,
}) => {
  await signInForPermissions(page, "管理者");
  const date = tokyoDate();
  const adminApi = "/api/v1/admin";
  const headers = { Origin: origin, "X-Demo-Employee": "admin" };
  const created = await page.request.post(adminApi + "/events", {
    headers,
    data: { name: "権限を検証する会", startDate: date },
  });
  expect(created.status()).toBe(201);
  const {
    id: series,
    occurrences: [{ id }],
  } = (await created.json()) as {
    id: string;
    occurrences: [{ id: string }];
  };
  if (!/^[0-9a-f-]{36}$/.test(id))
    throw new Error("Expected a test occurrence ID");
  runDisposableSql(`
    INSERT INTO event_attendances (occurrence_id, employee_id, attendance_date, recorded_at)
    VALUES
      ('${id}', '00000000-0000-4000-8000-000000000001', '${date}', '${date}T09:30:00+09:00'),
      ('${id}', '00000000-0000-4000-8000-000000000002', '${date}', '${date}T10:15:00+09:00');
  `);

  const context = await browser.newContext();
  try {
    const viewer = await context.newPage();
    await signInForPermissions(viewer, "法人営業部長");
    const button = (label: string) =>
      viewer.getByRole("button", { name: label, exact: true });
    await button("出欠管理").click();
    await expect(button("イベント管理")).toHaveCount(0);
    const viewerHeaders = { Origin: origin, "X-Demo-Employee": "manager" };
    const assignment =
      adminApi +
      "/employees/00000000-0000-4000-8000-000000000004/event-organizer";
    expect(
      (
        await viewer.request.put(assignment, { headers: viewerHeaders })
      ).status(),
    ).toBe(403);

    await page.getByRole("button", { name: "権限管理" }).click();
    await page.getByLabel("対象の社員").selectOption({ label: "法人営業部長" });
    await changePermission(
      page,
      "イベント担当者権限を付与",
      "法人営業部長の「イベント担当者権限」を付与",
    );
    await expect(
      page.getByText("法人営業部長の「イベント担当者権限」を付与しました。"),
    ).toBeVisible();
    await viewer.reload();
    await button("出欠管理").click();
    await button("イベント管理").click();
    const all = viewer.getByRole("region", {
      name: "権限を検証する会の出席結果",
    });
    await expect(all.getByText("社員B", { exact: true })).toBeVisible();
    await expect(button("イベント作成・QR管理")).toHaveCount(0);
    for (const [label, filename] of [
      [
        "この日の出欠をCSVで保存",
        "event-attendance-" + id + "-" + date.replaceAll("-", "") + ".csv",
      ],
      [
        "シリーズ全日程の出欠をCSVで保存",
        "event-attendance-series-" + series + ".csv",
      ],
    ]) {
      const pending = viewer.waitForEvent("download");
      await button(label).click();
      const file = await pending;
      expect(file.suggestedFilename()).toBe(filename);
      expect(await readFile(await file.path(), "utf8")).toContain(
        "出席,社員B,基盤開発課,",
      );
    }

    await changePermission(
      page,
      "イベント担当者権限を解除",
      "法人営業部長の「イベント担当者権限」を解除",
    );
    await expect(
      page.getByText("法人営業部長の「イベント担当者権限」を解除しました。"),
    ).toBeVisible();
    const denied = viewer.waitForResponse(
      (response) =>
        response.url().endsWith("/series/" + series + "/export") &&
        response.status() === 403,
    );
    const profile = viewer.waitForResponse(
      (response) =>
        response.url().endsWith("/api/v1/me") && response.status() === 200,
    );
    await button("シリーズ全日程の出欠をCSVで保存").click();
    await denied;
    await profile;
    await expect(
      viewer.getByText(
        "イベント担当者権限が解除されたため、イベント管理を閉じました。",
      ),
    ).toBeVisible();
    await expect(button("イベント管理")).toHaveCount(0);
    await expect(button("シリーズ全日程の出欠をCSVで保存")).toHaveCount(0);
    await expect(all).toHaveCount(0);
    const scoped = viewer.getByRole("region", { name: "選択日のイベント出席" });
    await expect(scoped.getByText("社員A", { exact: true })).toBeVisible();
    await expect(scoped.getByText("社員B", { exact: true })).toHaveCount(0);
    await expect(viewer.locator(".identity strong")).toHaveText("法人営業部長");

    await page.getByRole("button", { name: "監査記録" }).click();
    const audit = page.getByRole("list", { name: "権限操作の記録" });
    await expect(
      audit
        .getByRole("listitem")
        .filter({ hasText: "イベント担当者権限の解除" }),
    ).toContainText("変更済み");
    await expect(
      audit.getByRole("listitem").filter({ hasText: "権限不足で拒否" }),
    ).toContainText("イベント担当者権限の付与");
  } finally {
    await context.close();
  }
});

test("a live organizer-only session closes the event screen after a daily request is denied", async ({
  page,
  browser,
}) => {
  await signInForPermissions(page, "管理者");
  const headers = { Origin: origin, "X-Demo-Employee": "admin" };
  const yesterday = tokyoDate(new Date(Date.now() - 86400000));
  const created = await page.request.post("/api/v1/admin/events", {
    headers,
    data: {
      name: "日別閲覧の検証",
      startDate: yesterday,
      endDate: tokyoDate(),
    },
  });
  expect(created.status()).toBe(201);
  const viewerContext = await browser.newContext();
  try {
    const viewer = await viewerContext.newPage();
    await signInForPermissions(viewer, "イベント担当者");
    await viewer.getByRole("button", { name: "出欠管理", exact: true }).click();
    await expect(viewer.getByText("この日の出席者はいません。")).toBeVisible();
    const revoked = await page.request.delete(
      "/api/v1/admin/employees/00000000-0000-4000-8000-000000000010/event-organizer",
      { headers },
    );
    expect(revoked.status()).toBe(200);
    const denied = viewer.waitForResponse(
      (response) =>
        response.url().includes("/api/v1/event-attendance/occurrences/") &&
        response.status() === 403,
    );
    await viewer.getByLabel("出席を見る日付").fill(yesterday);
    await denied;
    await expect(
      viewer.getByRole("heading", { name: "今日の出社" }),
    ).toBeVisible();
    await expect(
      viewer.getByRole("button", { name: "出欠管理", exact: true }),
    ).toHaveCount(0);
    await expect(
      viewer.getByRole("heading", { name: "社内イベントの出席者" }),
    ).toHaveCount(0);
    await expect(viewer.locator(".identity strong")).toHaveText(
      "イベント担当者",
    );
  } finally {
    await viewerContext.close();
  }
});
