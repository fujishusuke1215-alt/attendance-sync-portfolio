import type { Page } from "@playwright/test";
import { dateLabel, tokyoDate } from "../src/calendar";
import {
  expect,
  limitedAccess,
  limitedOrigin,
  normalLink,
  origin,
  test,
} from "./support";

const adminEvents = "/api/v1/admin/events";
const occurrencePath = "/api/v1/admin/event-occurrences/";
const seriesPath = "/api/v1/admin/event-series/";

function button(page: Page, name: string) {
  return page.getByRole("button", { name, exact: true });
}

function day(offset: number) {
  return tokyoDate(new Date(Date.now() + offset * 86400000));
}

async function admin(page: Page) {
  await page.goto(normalLink);
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
}

async function create(
  page: Page,
  name: string,
  startDate: string,
  endDate: string,
) {
  const result = await page.request.post(adminEvents, {
    headers: { Origin: origin, "X-Demo-Employee": "admin" },
    data: { name, startDate, endDate },
  });
  expect(result.status()).toBe(201);
  return (await result.json()) as {
    id: string;
    occurrences: [{ id: string; editRevision: string }];
  };
}

async function editOccurrence(page: Page, seriesName: string) {
  const back = page.getByRole("button", {
    name: "シリーズ一覧へ戻る",
    exact: true,
  });
  if (await back.isVisible()) await back.click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name: seriesName, exact: true })
    .click();
  const list = page.getByRole("list", { name: seriesName + "の開催回" });
  await list.getByRole("button", { name: "開催回を編集" }).click();
  return list.getByRole("form", { name: "開催回の編集" });
}

test("administrator can edit a series name and the allowed occurrence fields at each stage", async ({
  page,
}) => {
  await admin(page);
  await create(page, "来週の勉強会", day(3), day(4));
  await create(page, "開催中の勉強会", day(-1), day(0));
  await create(page, "終了した勉強会", day(-4), day(-3));
  await button(page, "イベント作成・QR管理").click();

  const upcoming = await editOccurrence(page, "来週の勉強会");
  await upcoming.getByLabel("開催回名").fill("変更後の開催回");
  await expect(upcoming.getByLabel("開始日", { exact: true })).toBeEnabled();
  await upcoming.getByLabel("開始日", { exact: true }).fill(day(7));
  await upcoming.getByLabel("終了日", { exact: true }).fill(day(8));
  await upcoming.getByRole("button", { name: "変更を保存" }).click();
  const futureList = page.getByRole("list", { name: "来週の勉強会の開催回" });
  await expect(futureList).toContainText("変更後の開催回");
  await expect(
    futureList.getByRole("button", {
      name: "開催回の詳細を表示 第1回 変更後の開催回",
    }),
  ).toContainText(dateLabel(day(8)));

  const seriesRow = page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("listitem")
    .filter({
      has: page.getByRole("button", { name: "来週の勉強会", exact: true }),
    });
  await page
    .getByRole("button", { name: "シリーズ一覧へ戻る", exact: true })
    .click();
  await seriesRow.getByRole("button", { name: "シリーズ名を編集" }).click();
  const rename = page.getByRole("form", { name: "シリーズ名の編集" });
  await rename.getByLabel("シリーズ名").fill("新シリーズ名");
  await rename.getByRole("button", { name: "変更を保存" }).click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name: "新シリーズ名", exact: true })
    .click();
  await expect(
    page.getByRole("list", { name: "新シリーズ名の開催回" }),
  ).toContainText("変更後の開催回");

  const ongoing = await editOccurrence(page, "開催中の勉強会");
  await expect(ongoing.getByLabel("開始日", { exact: true })).toBeDisabled();
  const end = ongoing.getByLabel("終了日", { exact: true });
  await expect(end).toHaveAttribute("min", day(0));
  await end.fill(day(2));
  await ongoing.getByRole("button", { name: "変更を保存" }).click();
  const ongoingList = page.getByRole("list", {
    name: "開催中の勉強会の開催回",
  });
  await expect(
    ongoingList.getByRole("button", {
      name: "開催回の詳細を表示 第1回 開催中の勉強会",
    }),
  ).toContainText(dateLabel(day(2)));

  const ended = await editOccurrence(page, "終了した勉強会");
  await expect(ended.getByLabel("開始日", { exact: true })).toBeDisabled();
  await expect(ended.getByLabel("終了日", { exact: true })).toBeDisabled();
  await ended.getByLabel("開催回名").fill("終了後にも訂正");
  await ended.getByRole("button", { name: "変更を保存" }).click();
  const pastList = page.getByRole("list", { name: "終了した勉強会の開催回" });
  await expect(pastList).toContainText("終了後にも訂正");
  await expect(pastList).toContainText("第1回");
});

test("a stale edit explains how to reload, and edit endpoints enforce authorization and the LAN boundary", async ({
  page,
}) => {
  await admin(page);
  const startDate = day(3);
  const endDate = day(4);
  const event = await create(page, "同時編集の確認", startDate, endDate);
  const occurrence = event.occurrences[0];
  const path = occurrencePath + occurrence.id;
  const data = {
    name: "別の操作で更新",
    startDate,
    endDate,
    expectedRevision: occurrence.editRevision,
  };
  await button(page, "イベント作成・QR管理").click();
  const stale = await editOccurrence(page, "同時編集の確認");
  await stale.getByLabel("開催回名").fill("古いフォームの変更");
  expect(
    (
      await page.request.put(path, {
        headers: { Origin: origin, "X-Demo-Employee": "admin" },
        data,
      })
    ).status(),
  ).toBe(200);
  await stale.getByRole("button", { name: "変更を保存" }).click();
  await expect(stale.getByRole("alert")).toContainText(
    "別の操作が先に保存されました",
  );
  await stale.getByRole("button", { name: "最新の一覧を読み込む" }).click();
  await expect(
    page.getByRole("list", { name: "同時編集の確認の開催回" }),
  ).toContainText("別の操作で更新");

  await button(page, "社員を切り替える").click();
  await button(page, "イベント担当者").click();
  await expect(page.locator(".identity strong")).toHaveText("イベント担当者");
  const organizer = { Origin: origin, "X-Demo-Employee": "organizer" };
  expect(
    (await page.request.put(path, { headers: organizer, data })).status(),
  ).toBe(403);
  expect(
    (
      await page.request.put(seriesPath + event.id, {
        headers: organizer,
        data: { name: "拒否される", expectedRevision: "0" },
      })
    ).status(),
  ).toBe(403);

  await page.goto(
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
  );
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  expect(
    (
      await page.request.put(limitedOrigin + path, {
        headers: { Origin: limitedOrigin, "X-Demo-Employee": "admin" },
        data,
      })
    ).status(),
  ).toBe(404);
});
