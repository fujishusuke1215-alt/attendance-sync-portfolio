import type { Page } from "@playwright/test";
import { tokyoDate } from "../src/calendar";
import {
  chooseDemoAccount,
  expect,
  limitedAccess,
  limitedOrigin,
  normalLink,
  test,
} from "./support";

async function poster(page: Page, path: string) {
  const response = await page.request.get(path, {
    headers: { "X-Demo-Employee": "admin" },
  });
  expect(response.status()).toBe(200);
  const { occurrence, current } = (await response.json()) as {
    occurrence: { id: string };
    current: { url: string; image: string; revision: string };
  };
  const url = new URL(current.url);
  const fields = new URLSearchParams(url.hash.slice(1));
  expect(url.pathname).toBe("/qr-event");
  expect(fields.get("occurrence")).toBe(occurrence.id);
  expect(fields.has("access")).toBe(false);
  // The test runner uses distinct loopback origins for the desktop and phone gateways.
  return { ...current, phoneUrl: limitedOrigin + url.pathname + url.hash };
}

test("an administrator publishes an occurrence QR, and a phone browser records only event attendance", async ({
  page,
  browser,
}) => {
  await page.goto(normalLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page
    .getByRole("button", { name: "イベント作成・QR管理", exact: true })
    .click();
  const create = page.getByRole("form", { name: "シリーズと第1回を作成" });
  await create
    .getByLabel("シリーズ名（第1回の名前にも使います）")
    .fill("試作勉強会");
  await create
    .getByLabel("開始日")
    .fill(tokyoDate(new Date(Date.now() - 86400000)));
  await create
    .getByLabel("終了日（任意）")
    .fill(tokyoDate(new Date(Date.now() + 86400000)));
  await create
    .getByRole("button", { name: "シリーズを作成", exact: true })
    .click();
  await expect(page.getByText("シリーズと第1回を作成しました。")).toBeVisible();

  const events = await page.request.get("/api/v1/admin/events", {
    headers: { "X-Demo-Employee": "admin" },
  });
  expect(events.status()).toBe(200);
  const { series } = await events.json();
  const id = series[0].occurrences[0].id as string;
  const path = "/api/v1/admin/event-occurrences/" + id + "/qr";
  const occurrenceList = page.getByRole("list", {
    name: "試作勉強会の開催回",
  });
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name: "試作勉強会", exact: true })
    .click();
  await occurrenceList.getByRole("button", { name: "QRを表示・管理" }).click();
  const panel = page.getByRole("region", { name: "この回の出席用QRコード" });
  await expect(panel).toContainText("この開催回のQRは未発行です。");
  await panel.getByRole("button", { name: "発行状態を確認" }).click();
  await expect(panel).toContainText("この開催回のQRは未発行です。");
  await panel.getByRole("button", { name: "イベントQRを初回発行" }).click();
  const image = panel.getByRole("img", {
    name: "試作勉強会の掲示用イベントQR",
  });
  await expect(image).toBeVisible();
  await expect
    .poll(() => image.evaluate((img: HTMLImageElement) => img.naturalWidth))
    .toBeGreaterThan(0);
  const first = await poster(page, path);
  expect(first.revision).toBe("1");
  const download = page.waitForEvent("download");
  await panel.getByRole("button", { name: "QR画像をダウンロード" }).click();
  expect((await download).suggestedFilename()).toBe(`event-${id}-qr-1.png`);
  await panel.getByRole("button", { name: "QR管理を閉じる" }).click();
  await page
    .getByRole("button", { name: "QR管理を再表示", exact: true })
    .click();
  await expect(image).toHaveAttribute("src", first.image);

  const phone = await browser.newContext({
    viewport: { width: 390, height: 844 },
    isMobile: true,
    hasTouch: true,
  });
  try {
    const employee = await phone.newPage();
    await employee.goto(
      limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
    );
    await expect(
      employee.getByRole("heading", { name: "出社ノートを試す" }),
    ).toBeVisible();
    await employee.goto(first.phoneUrl);
    await expect(
      employee.getByText(
        "選んだ社員としてログインし、イベントへの出席を自動で記録します。出社の打刻は行いません。",
      ),
    ).toBeVisible();
    await chooseDemoAccount(employee, "社員A");
    const receipt = employee.getByRole("region", { name: "イベント出席受付" });
    await expect(receipt).toContainText("イベントの出席を記録しました");
    const time = await receipt.locator("time").getAttribute("datetime");
    expect(time).toBeTruthy();
    await expect(employee.getByText("未打刻", { exact: true })).toBeVisible();

    await employee.reload();
    await expect(employee.getByText("未打刻", { exact: true })).toBeVisible();
    await expect(receipt).toHaveCount(0);
    await employee.goto(first.phoneUrl);
    await expect(receipt).toContainText(
      "このイベントには今日すでに出席しています",
    );
    await expect(receipt.locator("time")).toHaveAttribute("datetime", time!);

    // Change the browser date only. PostgreSQL boundary coverage uses the injected Java clock.
    await employee.clock.setFixedTime(new Date("2027-01-31T14:59:59Z"));
    const eventPath = "/api/v1/me/event-attendances";
    let attempts = 0;
    employee.on("request", (request) => {
      if (
        request.method() === "POST" &&
        new URL(request.url()).pathname === eventPath
      )
        attempts++;
    });
    await employee.route(
      "**" + eventPath,
      async (route) => {
        const upstream = await route.fetch();
        expect(upstream.status()).toBe(200);
        await route.abort("failed");
      },
      { times: 1 },
    );
    await employee.goto(first.phoneUrl);
    await expect(receipt.getByRole("alert")).toContainText(
      "接続を確認できません",
    );
    await employee.clock.setFixedTime(new Date("2027-01-31T15:00:01Z"));
    await receipt.getByRole("button", { name: "もう一度試す" }).click();
    await expect(receipt.getByRole("alert")).toContainText(
      "日本時間の日付が変わりました",
    );
    await expect(receipt.getByRole("alert")).toContainText(
      "今日の出席にはイベント用QRコードをもう一度開いてください",
    );
    expect(attempts).toBe(1);
    await panel.getByRole("button", { name: "イベントQRを更新" }).click();
    const confirmation = panel.getByRole("group", {
      name: "イベントQR更新の確認",
    });
    await expect(confirmation).toContainText(
      "この開催回で現在掲示しているQRが使えなくなります。",
    );
    await confirmation.getByRole("button", { name: "キャンセル" }).click();
    await expect(image).toHaveAttribute("src", first.image);
    await panel.getByRole("button", { name: "イベントQRを更新" }).click();
    await confirmation.getByRole("button", { name: "更新を確定" }).click();
    await expect(panel).toContainText("発行番号 2");
    const replacement = await poster(page, path);
    expect(replacement.revision).toBe("2");
    await employee.goto(first.phoneUrl);
    await expect(receipt.getByRole("alert")).toContainText(
      "新しい掲示QRを読み取り直してください。",
    );
    await employee.goto(replacement.phoneUrl);
    await expect(receipt).toContainText(
      "このイベントには今日すでに出席しています",
    );
    await expect(receipt.locator("time")).toHaveAttribute("datetime", time!);
    await expect(employee.getByText("未打刻", { exact: true })).toBeVisible();

    const headers = { Origin: limitedOrigin, "X-Demo-Employee": "admin" };
    expect(
      (await employee.request.get(limitedOrigin + path, { headers })).status(),
    ).toBe(404);
    expect(
      (await employee.request.post(limitedOrigin + path, { headers })).status(),
    ).toBe(404);
    expect(
      (
        await employee.request.post(limitedOrigin + path + "/rotate", {
          headers,
          data: { expectedRevision: "2" },
        })
      ).status(),
    ).toBe(404);
    expect(
      (
        await employee.request.get(limitedOrigin + path + "/audit", { headers })
      ).status(),
    ).toBe(404);
  } finally {
    await phone.close();
  }
});
