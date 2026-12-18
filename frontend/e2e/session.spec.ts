import {
  chooseDemoAccount,
  expect,
  test,
  access,
  origin,
  checkIns,
  normalLink,
  select,
  limitedOrigin,
  limitedAccess,
} from "./support";

test("preview and session enforce authentication, origin and accepted identities", async ({
  page,
}) => {
  await page.context().clearCookies();
  await page.goto(origin);
  await expect(page.getByRole("alert")).toContainText("開発デモのQRが必要です");
  expect((await page.request.get(origin + "/demo/start")).status()).toBe(200);
  expect((await page.request.get(checkIns + "/today")).status()).toBe(401);
  expect(
    (
      await page.request.post("/demo/unlock", {
        headers: { Origin: "http://untrusted.invalid" },
        data: { key: access },
      })
    ).status(),
  ).toBe(403);
  expect(
    (
      await page.request.post("/demo/unlock", {
        headers: { Origin: origin },
        data: { key: "bad" },
      })
    ).status(),
  ).toBe(401);
  await page.goto(normalLink);
  const pcSession = await page.request.get(origin + "/demo/session");
  expect((await pcSession.json()).managementEnabled).toBe(true);
  await expect(
    page.getByRole("button", { name: "管理者", exact: true }),
  ).toBeVisible();
  await expect(select(page, "A")).toBeVisible();
  const noEmployee = await page.request.get(checkIns + "/today");
  expect(noEmployee.status()).toBe(401);
  expect((await noEmployee.json()).code).toBe("authentication_required");
  expect(
    (
      await page.request.post("/demo/session", {
        headers: { Origin: origin },
        data: { employee: "other" },
      })
    ).status(),
  ).toBe(400);
  expect((await page.request.get("/health/ready")).status()).toBe(404);
  await chooseDemoAccount(page, "社員A");
  await expect(page.locator(".identity strong")).toHaveText("社員A");
  expect(
    (
      await page.request.post(checkIns, {
        headers: { Origin: origin, "X-Demo-Employee": "a" },
        data: { qrToken: "Q".repeat(22), employeeId: "b" },
      })
    ).status(),
  ).toBe(400);
});

test("PC and personal preview omit public-only actions", async ({ page }) => {
  const publicCalls: string[] = [];
  page.on("request", (request) => {
    const path = new URL(request.url()).pathname;
    if (path === "/demo/reset" || path.startsWith("/demo/experience/"))
      publicCalls.push(path);
  });
  await page.goto(normalLink);
  await expect(select(page, "A")).toBeVisible();
  await expect(
    page.getByRole("button", { name: "新入社員として打刻を試す" }),
  ).toHaveCount(0);
  await expect(page.getByText("デモの保存期間とリセット")).toHaveCount(0);
  await page.goto(
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
  );
  await expect(
    page.getByRole("button", { name: "社員A", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "管理者", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "新入社員として打刻を試す" }),
  ).toHaveCount(0);
  await expect(page.getByText("デモの保存期間とリセット")).toHaveCount(0);
  await page.getByRole("button", { name: "社員A", exact: true }).click();
  await expect(page.locator(".identity strong")).toHaveText("社員A");
  await expect(page.getByRole("button", { name: "権限管理" })).toHaveCount(0);
  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "法人営業部長", exact: true }).click();
  await expect(page.locator(".identity strong")).toHaveText("法人営業部長");
  await expect(page.getByRole("button", { name: "出欠管理" })).toHaveCount(0);
  for (const path of [
    "/api/v1/team-attendance",
    "/api/v1/event-attendance/series",
    "/api/v1/access-log-reconciliation",
  ]) {
    expect(
      (
        await page.request.get(limitedOrigin + path, {
          headers: { "X-Demo-Employee": "manager" },
        })
      ).status(),
    ).toBe(404);
  }
  expect(
    (
      await page.request.get(limitedOrigin + "/api/v1/admin/permissions")
    ).status(),
  ).toBe(404);
  expect(publicCalls).toEqual([]);
});
