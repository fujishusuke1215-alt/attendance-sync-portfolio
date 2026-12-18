import { tokyoDate } from "../src/calendar";
import { expect, normalLink, origin, runDisposableSql, test } from "./support";

const adminEvents = "/api/v1/admin/events";
const occurrencePath = "/api/v1/admin/event-occurrences/";
const eventHeaders = { Origin: origin, "X-Demo-Employee": "admin" };

type CreatedSeries = {
  id: string;
  occurrences: Array<{
    id: string;
    occurrenceNumber: number;
    editRevision: string;
    startDate: string;
    endDate: string;
  }>;
};

function day(offset: number) {
  return tokyoDate(new Date(Date.now() + offset * 86400000));
}

async function createSeries(
  page: import("@playwright/test").Page,
  name: string,
  firstOccurrence: { name: string; offset: number },
) {
  const response = await page.request.post(adminEvents, {
    headers: eventHeaders,
    data: {
      name,
      startDate: day(firstOccurrence.offset),
    },
  });
  expect(response.status()).toBe(201);
  const created = (await response.json()) as CreatedSeries;
  const occurrence = created.occurrences[0];
  expect(occurrence).toBeTruthy();
  const renamed = await page.request.put(`${occurrencePath}${occurrence.id}`, {
    headers: eventHeaders,
    data: {
      name: firstOccurrence.name,
      startDate: day(firstOccurrence.offset),
      endDate: day(firstOccurrence.offset),
      expectedRevision: occurrence.editRevision,
    },
  });
  expect(renamed.status()).toBe(200);
  return created;
}

async function addOccurrence(
  page: import("@playwright/test").Page,
  seriesId: string,
  name: string,
  offset: number,
) {
  const response = await page.request.post(
    `/api/v1/admin/event-series/${seriesId}/events`,
    {
      headers: eventHeaders,
      data: { name, startDate: day(offset) },
    },
  );
  expect(response.status()).toBe(201);
  return (await response.json()) as { id: string; occurrenceNumber: number };
}

async function loginAdmin(page: import("@playwright/test").Page) {
  await page.goto(normalLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
}

test("event QR grid sorts and searches by occurrence while keeping the selected ID and QR scoped", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  await loginAdmin(page);
  const first = await createSeries(page, "かんたん勉強会", {
    name: "未来の回",
    offset: 4,
  });
  const ended = await addOccurrence(page, first.id, "終了回", 6);
  const endedQr = await page.request.post(`${occurrencePath}${ended.id}/qr`, {
    headers: eventHeaders,
  });
  expect(endedQr.status()).toBe(201);
  runDisposableSql(
    `UPDATE event_occurrences SET start_date = DATE '${day(-4)}', end_date = DATE '${day(-4)}' WHERE id = '${ended.id}'`,
  );
  const middle = await addOccurrence(page, first.id, "中間の回", 2);
  const other = await createSeries(page, "あさの勉強会", {
    name: "別シリーズの回",
    offset: 3,
  });
  await createSeries(page, "さくら勉強会", {
    name: "別の開催回",
    offset: 5,
  });
  const futureId = first.occurrences[0].id;
  const otherId = other.occurrences[0].id;
  const qrGets: string[] = [];
  const qrPosts: string[] = [];
  page.on("request", (request) => {
    const match = request
      .url()
      .match(/\/api\/v1\/admin\/event-occurrences\/([^/?]+)\/qr(?:\/rotate)?$/);
    if (!match) return;
    if (request.method() === "GET") qrGets.push(match[1]);
    if (request.method() === "POST") qrPosts.push(match[1]);
  });

  await page
    .getByRole("button", { name: "イベント作成・QR管理", exact: true })
    .click();
  const seriesPanel = page.getByRole("region", { name: "イベントシリーズ" });
  await expect(seriesPanel.locator(".event-qr-series-select")).toHaveText([
    "あさの勉強会",
    "かんたん勉強会",
    "さくら勉強会",
  ]);
  await expect(page.locator(".event-qr-grid-series")).toBeVisible();
  await expect(page.locator(".event-qr-grid-occurrences")).toBeVisible();
  await expect(page.locator(".event-qr-grid-detail")).toBeVisible();
  await expect(page.locator(".event-qr-grid")).toHaveCSS(
    "grid-template-columns",
    /\S+\s+\S+\s+\S+/,
  );

  await seriesPanel
    .getByRole("button", { name: "かんたん勉強会", exact: true })
    .click();
  const occurrenceList = page.getByRole("list", {
    name: "かんたん勉強会の開催回",
  });
  await expect(occurrenceList.getByRole("listitem")).toHaveCount(3);
  await expect(
    page.getByText("一覧から開催回を選ぶと、日程とQRコードを確認できます。"),
  ).toBeVisible();
  expect(qrGets).toEqual([]);
  expect(qrPosts).toEqual([]);

  const dateSort = page.getByRole("button", { name: "開催日で並べ替え" });
  await expect(dateSort).toHaveAccessibleDescription("古い順");
  const names = occurrenceList.locator(".event-qr-occurrence-select strong");
  await expect(names).toHaveText(["終了回", "中間の回", "未来の回"]);
  await expect(
    occurrenceList.getByRole("button", {
      name: "開催回の詳細を表示 第2回 終了回",
    }),
  ).toBeVisible();
  await occurrenceList
    .getByRole("button", { name: "開催回の詳細を表示 第1回 未来の回" })
    .click();
  await expect(page.getByText("第1回 · 未来の回")).toBeVisible();
  await expect(
    page.getByRole("region", { name: "この回の出席用QRコード" }),
  ).toContainText("この開催回のQRは未発行です。");
  expect(qrGets).toEqual([futureId]);
  await dateSort.click();
  await expect(dateSort).toHaveAccessibleDescription("新しい順");
  await expect(names).toHaveText(["未来の回", "中間の回", "終了回"]);
  await expect(page.getByText("第1回 · 未来の回")).toBeVisible();
  await expect(
    occurrenceList.getByRole("button", {
      name: "開催回の詳細を表示 第1回 未来の回",
    }),
  ).toHaveAttribute("aria-current", "true");
  await expect(
    occurrenceList.getByRole("button", {
      name: "開催回の詳細を表示 第2回 終了回",
    }),
  ).toBeVisible();
  expect(qrGets).toEqual([futureId]);

  const search = page.getByLabel("開催回名を検索");
  await search.fill("終了回");
  await expect(occurrenceList.getByRole("listitem")).toHaveCount(1);
  await expect(page.getByText("第1回 · 未来の回")).toBeVisible();
  await search.fill("");
  await expect(occurrenceList.getByRole("listitem")).toHaveCount(3);

  const endedRow = occurrenceList
    .getByRole("listitem")
    .filter({ hasText: "終了回" });
  await endedRow.getByRole("button", { name: "QRを表示・管理" }).click();
  const endedPanel = page.getByRole("region", {
    name: "この回の出席用QRコード",
  });
  await expect(endedPanel).toContainText(
    "開催期間が終了しました。印刷設定は変更できません。",
  );
  await expect(endedPanel).toContainText("印刷設定は変更できません");
  await expect(
    endedPanel.getByRole("button", { name: "印刷デザインを開く" }),
  ).toHaveCount(0);
  await expect(
    endedPanel.getByRole("img", { name: "終了回の掲示用イベントQR" }),
  ).toBeVisible();
  const endedDownload = page.waitForEvent("download");
  await endedPanel
    .getByRole("button", { name: "QR画像をダウンロード" })
    .click();
  expect((await endedDownload).suggestedFilename()).toBe(
    `event-${ended.id}-qr-1.png`,
  );
  await expect(
    page
      .getByRole("region", { name: "選択した開催回の詳細" })
      .getByText("終了", { exact: true }),
  ).toBeVisible();
  await expect(
    endedPanel.getByRole("button", { name: "イベントQRを初回発行" }),
  ).toHaveCount(0);
  await expect(
    endedPanel.getByRole("button", { name: "イベントQRを更新" }),
  ).toHaveCount(0);
  expect(qrGets).toEqual([futureId, ended.id, ended.id]);

  await seriesPanel
    .getByRole("button", { name: "あさの勉強会", exact: true })
    .click();
  await expect(page.getByText("別シリーズの回", { exact: true })).toBeVisible();
  await expect(
    page.getByRole("region", { name: "この回の出席用QRコード" }),
  ).toHaveCount(0);
  expect(qrGets).toEqual([futureId, ended.id, ended.id]);

  await page
    .getByRole("list", { name: "あさの勉強会の開催回" })
    .getByRole("button", { name: "開催回の詳細を表示 第1回 別シリーズの回" })
    .click();
  const otherPanel = page.getByRole("region", {
    name: "この回の出席用QRコード",
  });
  await expect(otherPanel).toContainText("この開催回のQRは未発行です。");
  await expect(
    otherPanel.getByRole("button", { name: "イベントQRを初回発行" }),
  ).toBeVisible();
  expect(qrGets).toEqual([futureId, ended.id, ended.id, otherId]);
  expect(qrPosts).toEqual([]);

  await seriesPanel
    .getByRole("button", { name: "かんたん勉強会", exact: true })
    .click();
  await occurrenceList
    .getByRole("button", { name: "開催回の詳細を表示 第1回 未来の回" })
    .click();
  const futurePanel = page.getByRole("region", {
    name: "この回の出席用QRコード",
  });
  await futurePanel
    .getByRole("button", { name: "イベントQRを初回発行" })
    .click();
  await expect(
    futurePanel.getByRole("img", { name: "未来の回の掲示用イベントQR" }),
  ).toBeVisible();
  expect(qrPosts).toEqual([futureId]);
  await expect(
    futurePanel.getByText("発行番号 1", { exact: false }),
  ).toBeVisible();

  const download = page.waitForEvent("download");
  await futurePanel
    .getByRole("button", { name: "QR画像をダウンロード" })
    .click();
  expect((await download).suggestedFilename()).toBe(
    `event-${futureId}-qr-1.png`,
  );
  await futurePanel.getByRole("button", { name: "印刷デザインを開く" }).click();
  await expect(
    page.getByRole("region", { name: "印刷デザイン" }),
  ).toBeVisible();

  const detailColumns = page.locator(".event-qr-grid");
  await expect(detailColumns).toBeVisible();
  expect(middle.id).not.toBe(futureId);
});

test("narrow event QR grid opens series, occurrence, and detail in order with back navigation", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await loginAdmin(page);
  const series = await createSeries(page, "モバイル用イベント", {
    name: "モバイル開催回",
    offset: 3,
  });
  const occurrenceId = series.occurrences[0].id;
  const qrGets: string[] = [];
  const qrPosts: string[] = [];
  page.on("request", (request) => {
    const match = request
      .url()
      .match(/\/api\/v1\/admin\/event-occurrences\/([^/?]+)\/qr$/);
    if (match && request.method() === "GET") qrGets.push(match[1]);
    if (match && request.method() === "POST") qrPosts.push(match[1]);
  });

  await page
    .getByRole("button", { name: "イベント作成・QR管理", exact: true })
    .click();
  const seriesPanel = page.locator(".event-qr-grid-series");
  const occurrencePanel = page.locator(".event-qr-grid-occurrences");
  const detailPanel = page.locator(".event-qr-grid-detail");
  await expect(seriesPanel).toBeVisible();
  await expect(occurrencePanel).toBeHidden();
  await expect(detailPanel).toBeHidden();
  expect(qrGets).toEqual([]);

  await seriesPanel
    .getByRole("button", { name: "モバイル用イベント", exact: true })
    .click();
  await expect(seriesPanel).toBeHidden();
  await expect(occurrencePanel).toBeVisible();
  await expect(
    occurrencePanel.getByRole("heading", { name: "モバイル用イベント" }),
  ).toBeFocused();
  await expect(detailPanel).toBeHidden();
  expect(qrGets).toEqual([]);

  await occurrencePanel
    .getByRole("button", { name: "開催回の詳細を表示 第1回 モバイル開催回" })
    .click();
  await expect(seriesPanel).toBeHidden();
  await expect(occurrencePanel).toBeHidden();
  await expect(detailPanel).toBeVisible();
  await expect(
    detailPanel.getByRole("heading", { name: "選択した開催回の詳細" }),
  ).toBeFocused();
  await expect(
    detailPanel.getByRole("region", { name: "この回の出席用QRコード" }),
  ).toContainText("この開催回のQRは未発行です。");
  expect(qrGets).toEqual([occurrenceId]);
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);

  await detailPanel.getByRole("button", { name: "開催回一覧へ戻る" }).click();
  await expect(occurrencePanel).toBeVisible();
  await expect(detailPanel).toBeHidden();
  await expect(occurrencePanel.getByRole("listitem")).toHaveCount(1);
  await occurrencePanel
    .getByRole("button", { name: "シリーズ一覧へ戻る" })
    .click();
  await expect(seriesPanel).toBeVisible();
  await expect(occurrencePanel).toBeHidden();
  expect(qrGets).toEqual([occurrenceId]);

  await seriesPanel
    .getByRole("button", { name: "モバイル用イベント", exact: true })
    .click();
  const manage = occurrencePanel.getByRole("button", {
    name: "QRを表示・管理",
  });
  await manage.click();
  const back = detailPanel.getByRole("button", { name: "開催回一覧へ戻る" });
  const qr = detailPanel.getByRole("region", {
    name: "この回の出席用QRコード",
  });
  await expect(qr).toContainText("この開催回のQRは未発行です。");
  await back.click();
  await expect(manage).toBeVisible();
  await expect(manage).toBeFocused();
  await expect.soft(manage).toHaveAttribute("aria-expanded", "false");
  await manage.press("Enter");
  await expect(qr).toContainText("この開催回のQRは未発行です。");
  expect(qrGets).toEqual([occurrenceId, occurrenceId, occurrenceId]);
  expect(qrPosts).toEqual([]);
});

test("event dates can be sorted without clipping the list or its actions at intermediate and phone widths", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1024, height: 900 });
  await loginAdmin(page);
  const series = await createSeries(page, "日付順の確認", {
    name: "後の開催回",
    offset: 5,
  });
  await addOccurrence(page, series.id, "先の開催回", 2);
  await page.getByRole("button", { name: "イベント作成・QR管理" }).click();
  await page.getByRole("button", { name: "日付順の確認", exact: true }).click();
  const panel = page.getByRole("region", { name: "開催回一覧" });
  const names = panel.locator(".event-qr-occurrence-select strong");
  await expect(names).toHaveText(["先の開催回", "後の開催回"]);
  for (const width of [1024, 768, 1280, 1440, 390]) {
    await page.setViewportSize({ width, height: 900 });
    await expect(panel).toBeVisible();
    const fits = await panel.evaluate(
      (list) =>
        list.scrollWidth <= list.clientWidth &&
        [...list.querySelectorAll("button, strong")].every((element) => {
          if (!element.getClientRects().length) return true;
          const rect = element.getBoundingClientRect();
          return (
            rect.width > 0 &&
            rect.right <= list.getBoundingClientRect().right + 1
          );
        }),
    );
    expect.soft(fits, `開催回一覧の表示幅 ${width}px`).toBe(true);
  }
  const sort = panel.getByRole("button", { name: "開催日で並べ替え" });
  await expect(sort).toBeVisible();
  await sort.press("Enter");
  await expect(sort).toHaveAccessibleDescription("新しい順");
  await expect(names).toHaveText(["後の開催回", "先の開催回"]);
  await sort.press("Enter");
  await expect(sort).toHaveAccessibleDescription("古い順");
  await expect(names).toHaveText(["先の開催回", "後の開催回"]);
});
