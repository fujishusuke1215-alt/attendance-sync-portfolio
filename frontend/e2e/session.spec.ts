import {
  expect,
  test,
  access,
  origin,
  checkIns,
  normalLink,
  select,
} from "./support";

test("preview and session enforce authentication, origin and accepted identities", async ({
  page,
}) => {
  await page.goto(origin);
  await expect(page.getByRole("alert")).toContainText("開発デモのQRが必要です");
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
  await select(page, "A").click();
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
