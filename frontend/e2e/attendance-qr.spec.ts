import type { Page } from "@playwright/test";
import {
  access,
  attendanceQr,
  chooseDemoAccount,
  expect,
  limitedOrigin,
  limitedAccess,
  normalLink,
  resultTime,
  test,
} from "./support";

async function displayedQr(page: Page) {
  const response = await page.request.get(attendanceQr, {
    headers: { "X-Demo-Employee": "admin" },
  });
  expect(response.status()).toBe(200);
  const { current } = (await response.json()) as {
    current: { url: string; image: string; revision: string };
  };
  expect(current.image).toMatch(/^data:image\/png;base64,/);
  const url = new URL(current.url);
  expect(url.pathname).toBe("/qr-check-in");
  expect(new URLSearchParams(url.hash.slice(1)).has("access")).toBe(false);
  return current;
}

test("administrator issues and replaces the posted QR; the old scan is rejected after a punch", async ({
  page,
  browser,
}) => {
  await page.goto(normalLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "出社打刻用QR", exact: true }).click();
  await expect(
    page.getByText("出社用のQRコードはまだありません。"),
  ).toBeVisible();
  await page.getByRole("button", { name: "発行状態を確認" }).click();
  await expect(page.getByText("発行・更新記録はありません。")).toBeVisible();

  await page.getByRole("button", { name: "QRを初回発行" }).click();
  const image = page.getByRole("img", { name: "掲示用の出社打刻QR" });
  await expect(image).toBeVisible();
  await expect
    .poll(() =>
      image.evaluate((element: HTMLImageElement) => element.naturalWidth),
    )
    .toBeGreaterThan(0);
  const first = await displayedQr(page);
  expect(first.revision).toBe("1");
  const download = page.waitForEvent("download");
  await page.getByRole("button", { name: "QR画像をダウンロード" }).click();
  expect((await download).suggestedFilename()).toBe("attendance-qr-1.png");
  await page.getByRole("button", { name: "発行状態を確認" }).click();
  await expect(image).toHaveAttribute("src", first.image);

  const employeeContext = await browser.newContext();
  try {
    const employee = await employeeContext.newPage();
    await employee.goto(normalLink);
    await chooseDemoAccount(employee, "社員A");
    await expect(employee.getByText("未打刻", { exact: true })).toBeVisible();
    await expect(
      employee.getByRole("button", { name: "出社打刻用QR", exact: true }),
    ).toHaveCount(0);
    await employee.goto(first.url);
    await expect(employee.getByText("出社を記録しました")).toBeVisible();
    const firstTime = await resultTime(employee).getAttribute("datetime");
    expect(firstTime).toBeTruthy();

    await page.getByRole("button", { name: "QRを更新", exact: true }).click();
    const confirm = page.getByRole("group", { name: "QR更新の確認" });
    await expect(confirm).toContainText(
      "現在掲示しているQRが使えなくなります。",
    );
    await confirm.getByRole("button", { name: "キャンセル" }).click();
    await expect(image).toHaveAttribute("src", first.image);
    await page.getByRole("button", { name: "QRを更新", exact: true }).click();
    await confirm.getByRole("button", { name: "更新を確定" }).click();
    await expect(
      page.getByText("QRを更新しました。掲示しているQRを差し替えてください。"),
    ).toBeVisible();
    await expect(image).not.toHaveAttribute("src", first.image);
    const replacement = await displayedQr(page);
    expect(replacement.revision).toBe("2");
    const records = page.getByRole("list", { name: "QR発行と更新の記録" });
    await expect(records.getByRole("listitem")).toHaveCount(2);
    await expect(records).toContainText("管理者");

    await employee.goto(first.url);
    await expect(employee.getByRole("alert")).toContainText(
      "新しい掲示QRを読み取り直してください。",
    );
    await employee.goto(replacement.url);
    await expect(employee.getByText("今日は打刻済みです")).toBeVisible();
    await expect(resultTime(employee)).toHaveAttribute("datetime", firstTime!);
  } finally {
    await employeeContext.close();
  }
});

test("the phone preview never exposes management routes even for the administrator demo account", async ({
  page,
  activeQr,
}) => {
  expect(
    (
      await page.request.post(limitedOrigin + "/demo/unlock", {
        headers: { Origin: limitedOrigin },
        data: { key: access },
      })
    ).status(),
  ).toBe(401);
  await page.goto(
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
  );
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
  await expect(
    page.getByRole("button", { name: "出社打刻用QR", exact: true }),
  ).toHaveCount(0);
  await expect(
    page.getByRole("button", { name: "権限管理", exact: true }),
  ).toHaveCount(0);
  const headers = { Origin: limitedOrigin, "X-Demo-Employee": "admin" };
  for (const path of [
    attendanceQr,
    attendanceQr + "/audit",
    "/api/v1/admin/permissions",
  ]) {
    expect(
      (await page.request.get(limitedOrigin + path, { headers })).status(),
    ).toBe(404);
  }
  expect(
    (
      await page.request.post(limitedOrigin + attendanceQr, { headers })
    ).status(),
  ).toBe(404);
  expect(
    (
      await page.request.post(limitedOrigin + attendanceQr + "/rotate", {
        headers,
        data: { expectedRevision: "1" },
      })
    ).status(),
  ).toBe(404);
  await page.goto(
    limitedOrigin +
      "/qr-check-in#" +
      new URLSearchParams({ qr: activeQr.token }),
  );
  await expect(page.getByText("出社を記録しました")).toBeVisible();
});
