import type { Page } from "@playwright/test";
import { tokyoDate } from "../src/calendar";
import {
  chooseDemoAccount,
  expect,
  limitedAccess,
  limitedOrigin,
  normalLink,
  origin,
  test,
} from "./support";

const adminEvents = "/api/v1/admin/events";
const adminOccurrences = "/api/v1/admin/event-occurrences/";
const hidden = adminOccurrences + "hidden";

function button(page: Page, name: string) {
  return page.getByRole("button", { name, exact: true });
}

async function poster(page: Page, occurrence: string) {
  const response = await page.request.get(
    adminOccurrences + occurrence + "/qr",
    {
      headers: { "X-Demo-Employee": "admin" },
    },
  );
  expect(response.status()).toBe(200);
  const { current } = (await response.json()) as {
    current: { url: string; revision: string };
  };
  const url = new URL(current.url);
  return { ...current, phoneUrl: limitedOrigin + url.pathname + url.hash };
}

test("an administrator hides and restores the second occurrence and issues a replacement QR", async ({
  page,
  browser,
}) => {
  await page.goto(normalLink);
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  const headers = { Origin: origin, "X-Demo-Employee": "admin" };
  const dates = {
    startDate: tokyoDate(new Date(Date.now() - 86400000)),
    endDate: tokyoDate(new Date(Date.now() + 86400000)),
  };
  const created = await page.request.post(adminEvents, {
    headers,
    data: { name: "公開講座", ...dates },
  });
  expect(created.status()).toBe(201);
  const { id: seriesId } = (await created.json()) as { id: string };
  const addPath = "/api/v1/admin/event-series/" + seriesId + "/events";
  const added = await page.request.post(addPath, {
    headers,
    data: { name: "質問会", ...dates },
  });
  expect(added.status()).toBe(201);
  const { id } = (await added.json()) as { id: string };
  const third = await page.request.post(addPath, {
    headers,
    data: { name: "発表会", ...dates },
  });
  expect(third.status()).toBe(201);

  await button(page, "イベント作成・QR管理").click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name: "公開講座", exact: true })
    .click();
  const list = page.getByRole("list", { name: "公開講座の開催回" });
  const second = list
    .getByRole("listitem")
    .filter({ has: page.getByText("質問会", { exact: true }) });
  const after = list
    .getByRole("listitem")
    .filter({ has: page.getByText("発表会", { exact: true }) });
  await expect(second).toContainText("第2回");
  await second.getByRole("button", { name: "QRを表示・管理" }).click();
  const qrPanel = page.getByRole("region", { name: "この回の出席用QRコード" });
  await qrPanel.getByRole("button", { name: "イベントQRを初回発行" }).click();
  await expect(qrPanel.getByText("発行番号 1", { exact: false })).toBeVisible();
  const firstQr = await poster(page, id);
  await qrPanel.getByRole("button", { name: "QR管理を閉じる" }).click();
  await button(page, "開催回一覧へ戻る").click();

  const phone = await browser.newContext();
  const organizer = await browser.newContext();
  try {
    const employee = await phone.newPage();
    await employee.goto(
      limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
    );
    await chooseDemoAccount(employee, "社員A");
    await employee.goto(firstQr.phoneUrl);
    const receipt = employee.getByRole("region", { name: "イベント出席受付" });
    await expect(receipt).toContainText("イベントの出席を記録しました");
    const time = (await receipt.locator("time").getAttribute("datetime"))!;

    await second.getByRole("button", { name: "非表示にする" }).click();
    const confirmation = second.getByRole("group", { name: "非表示の確認" });
    await expect(confirmation).toContainText(
      "掲示したイベントQRは使えなくなります。",
    );
    await expect(confirmation).toContainText("出欠記録は全日程CSVに残ります。");
    await confirmation.getByRole("button", { name: "非表示を確定" }).click();
    await expect(second).toHaveCount(0);
    await expect(after).toContainText("第3回");
    await employee.goto(firstQr.phoneUrl);
    await expect(receipt.getByRole("alert")).toContainText(
      "新しい掲示QRを読み取り直してください。",
    );

    const viewer = await organizer.newPage();
    await viewer.goto(normalLink);
    await chooseDemoAccount(viewer, "イベント担当者");
    const read = "/api/v1/event-attendance/";
    const viewerHeaders = { "X-Demo-Employee": "organizer" };
    const catalog = await viewer.request.get(read + "series", {
      headers: viewerHeaders,
    });
    expect(catalog.status()).toBe(200);
    expect(await catalog.text()).not.toContain("質問会");
    const seriesCsv = await viewer.request.get(
      read + "series/" + seriesId + "/export",
      { headers: viewerHeaders },
    );
    expect(seriesCsv.status()).toBe(200);
    expect(await seriesCsv.text()).toContain(
      ",2,質問会," + tokyoDate() + ",出席,社員A,東日本営業課,",
    );

    await button(page, "非表示の開催回").click();
    const hiddenRow = page
      .getByRole("list", { name: "非表示の開催回" })
      .getByRole("listitem");
    await expect(hiddenRow).toContainText("第2回");
    await hiddenRow.getByRole("button", { name: "復元する" }).click();
    const restore = hiddenRow.getByRole("group", { name: "復元の確認" });
    await expect(restore).toContainText(
      "非表示にする前のQRは失効したままです。",
    );
    await restore.getByRole("button", { name: "復元を確定" }).click();
    await expect(page.getByText("非表示の開催回はありません。")).toBeVisible();
    await button(page, "通常の開催回").click();
    await page
      .getByRole("region", { name: "イベントシリーズ" })
      .getByRole("button", { name: "公開講座", exact: true })
      .click();
    await expect(second).toContainText("第2回");
    await expect(second).toContainText("開催期間中");
    await expect(after).toContainText("第3回");
    await employee.goto(firstQr.phoneUrl);
    await expect(receipt.getByRole("alert")).toContainText("このQRは無効です");

    await second.getByRole("button", { name: "QRを表示・管理" }).click();
    const replacementPanel = page.getByRole("region", {
      name: "この回の出席用QRコード",
    });
    await replacementPanel
      .getByRole("button", { name: "イベントQRを初回発行" })
      .click();
    await expect(
      replacementPanel.getByText("発行番号 2", { exact: false }),
    ).toBeVisible();
    const replacement = await poster(page, id);
    expect(replacement.url).not.toBe(firstQr.url);
    await employee.goto(replacement.phoneUrl);
    await expect(receipt).toContainText(
      "このイベントには今日すでに出席しています",
    );
    await expect(receipt.locator("time")).toHaveAttribute("datetime", time);
  } finally {
    await organizer.close();
    await phone.close();
  }
});

test("upcoming and ended occurrences can be hidden and restored from the administrator screen", async ({
  page,
}) => {
  await page.goto(normalLink);
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  const headers = { Origin: origin, "X-Demo-Employee": "admin" };
  const events = [
    { name: "来月の説明会", offset: 30, state: "開催前" },
    { name: "先月の説明会", offset: -30, state: "終了" },
  ];
  for (const event of events) {
    const startDate = tokyoDate(new Date(Date.now() + event.offset * 86400000));
    expect(
      (
        await page.request.post(adminEvents, {
          headers,
          data: { name: event.name, startDate },
        })
      ).status(),
    ).toBe(201);
  }
  await button(page, "イベント作成・QR管理").click();
  for (const event of events) {
    if (await button(page, "シリーズ一覧へ戻る").count())
      await button(page, "シリーズ一覧へ戻る").click();
    await page
      .getByRole("region", { name: "イベントシリーズ" })
      .getByRole("button", { name: event.name, exact: true })
      .click();
    const occurrence = page
      .getByRole("list", { name: event.name + "の開催回" })
      .getByRole("listitem");
    await expect(occurrence).toContainText(event.state);
    await occurrence.getByRole("button", { name: "非表示にする" }).click();
    await occurrence.getByRole("button", { name: "非表示を確定" }).click();
    await expect(occurrence).toHaveCount(0);
  }
  await button(page, "非表示の開催回").click();
  const hiddenList = page.getByRole("list", { name: "非表示の開催回" });
  for (const event of events) {
    const row = hiddenList
      .getByRole("listitem")
      .filter({ hasText: event.name });
    await row.getByRole("button", { name: "復元する" }).click();
    await row.getByRole("button", { name: "復元を確定" }).click();
    await expect(row).toHaveCount(0);
  }
  await button(page, "通常の開催回").click();
  for (const event of events) {
    const back = button(page, "シリーズ一覧へ戻る");
    if (await back.isVisible()) await back.click();
    await page
      .getByRole("region", { name: "イベントシリーズ" })
      .getByRole("button", { name: event.name, exact: true })
      .click();
    await expect(
      page.getByRole("list", { name: event.name + "の開催回" }),
    ).toContainText(event.state);
  }
});

test("visibility administration is forbidden for an organizer and blocked on the LAN for administrators", async ({
  page,
}) => {
  const id = "00000000-0000-4000-8000-000000000099";
  await page.goto(normalLink);
  await button(page, "イベント担当者").click();
  await expect(page.locator(".identity strong")).toHaveText("イベント担当者");
  const headers = { Origin: origin, "X-Demo-Employee": "organizer" };
  expect((await page.request.get(hidden, { headers })).status()).toBe(403);
  for (const command of ["hide", "restore"]) {
    expect(
      (
        await page.request.post(adminOccurrences + id + "/" + command, {
          headers,
        })
      ).status(),
    ).toBe(403);
  }

  await page.goto(
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
  );
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  await expect(button(page, "イベント作成・QR管理")).toHaveCount(0);
  const limited = { Origin: limitedOrigin, "X-Demo-Employee": "admin" };
  expect(
    (
      await page.request.get(limitedOrigin + hidden, { headers: limited })
    ).status(),
  ).toBe(404);
  for (const command of ["hide", "restore"]) {
    expect(
      (
        await page.request.post(
          limitedOrigin + adminOccurrences + id + "/" + command,
          { headers: limited },
        )
      ).status(),
    ).toBe(404);
  }
});
