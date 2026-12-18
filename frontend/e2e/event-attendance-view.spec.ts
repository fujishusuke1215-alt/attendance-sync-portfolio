import { readFile } from "node:fs/promises";
import type { Page } from "@playwright/test";
import { tokyoDate } from "../src/calendar";
import { expect, normalLink, origin, runDisposableSql, test } from "./support";

const catalog = "/api/v1/event-attendance/series";
const team = "/api/v1/team-attendance";
const adminEvents = "/api/v1/admin/events";

function button(page: Page, name: string) {
  return page.getByRole("button", { name, exact: true });
}

async function signIn(page: Page, label: string) {
  await button(page, label).click();
  await expect(page.locator(".identity strong")).toHaveText(label);
}

function offsetDay(days: number) {
  return tokyoDate(new Date(Date.now() + days * 86400000));
}

async function prepareEvents(page: Page) {
  const first = offsetDay(-2);
  const second = offsetDay(-1);
  const today = offsetDay(0);
  const headers = { Origin: origin, "X-Demo-Employee": "admin" };
  await signIn(page, "管理者");
  const seriesResponse = await page.request.post(adminEvents, {
    headers,
    data: { name: "架空の勉強会", startDate: first, endDate: today },
  });
  expect(seriesResponse.status()).toBe(201);
  const series = (await seriesResponse.json()) as {
    id: string;
    occurrences: [{ id: string }];
  };
  const additional = await page.request.post(
    "/api/v1/admin/event-series/" + series.id + "/events",
    {
      headers,
      data: { name: "準備回", startDate: offsetDay(-3) },
    },
  );
  expect(additional.status()).toBe(201);
  const extra = await page.request.post(adminEvents, {
    headers,
    data: { name: "別のシリーズ", startDate: first },
  });
  expect(extra.status()).toBe(201);
  const otherSeries = (await extra.json()) as { id: string };
  const id = series.occurrences[0].id;
  if (!/^[0-9a-f-]{36}$/.test(id))
    throw new Error("Expected a test occurrence ID");
  runDisposableSql(`
    INSERT INTO event_attendances (occurrence_id, employee_id, attendance_date, recorded_at)
    VALUES
      ('${id}', '00000000-0000-4000-8000-000000000001', '${first}', '${first}T09:30:00+09:00'),
      ('${id}', '00000000-0000-4000-8000-000000000002', '${first}', '${first}T10:15:00+09:00'),
      ('${id}', '00000000-0000-4000-8000-000000000009', '${first}', '${first}T11:30:00+09:00'),
      ('${id}', '00000000-0000-4000-8000-000000000008', '${second}', '${second}T09:30:00+09:00');
  `);
  await button(page, "社員を切り替える").click();
  return {
    id,
    first,
    second,
    today,
    seriesId: series.id,
    otherSeriesId: otherSeries.id,
  };
}

test("a combined viewer sees scoped attendance in the team tab and all present employees in the event tab", async ({
  page,
}) => {
  await page.goto(normalLink);
  const { id, first, second, today } = await prepareEvents(page);
  await signIn(page, "法人営業部長兼イベント担当者");
  const eventRequests: string[] = [];
  page.on("request", (request) => {
    const url = new URL(request.url());
    if (url.pathname.startsWith("/api/v1/event-attendance/"))
      eventRequests.push(url.pathname);
  });
  await button(page, "出欠管理").click();
  const tabs = page.getByRole("navigation", { name: "出欠管理の機能" });
  await expect(tabs.getByRole("button", { name: "出勤管理" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await page.getByLabel("対象日").fill(first);
  const teamMembers = page.getByRole("list", {
    name: "担当メンバーの出勤状況",
  });
  await expect(teamMembers.getByRole("listitem")).toHaveCount(5);
  await expect(teamMembers.getByText("社員B", { exact: true })).toHaveCount(0);
  const eventArea = page.getByRole("region", { name: "選択日のイベント出席" });
  const within = eventArea.getByRole("list", {
    name: "架空の勉強会の出席者",
    exact: true,
  });
  await expect(within.getByRole("listitem")).toHaveCount(2);
  await expect(within.getByText("社員A", { exact: true })).toBeVisible();
  const multi = within.getByRole("listitem").filter({ hasText: "社員D" });
  await expect(multi).toHaveCount(1);
  await expect(multi).toContainText("法人営業部");
  await expect(multi).not.toContainText("営業企画部");
  await expect(multi).not.toContainText("品質保証部");
  await expect(eventArea.getByText("技術本部")).toHaveCount(0);
  await expect(eventArea.getByText("社員B", { exact: true })).toHaveCount(0);
  await expect(
    eventArea.getByText("この日は担当部署からの出席者はいません。"),
  ).toBeVisible();
  await expect(button(page, "この日の出欠をCSVで保存")).toHaveCount(0);
  await expect(button(page, "シリーズ全日程の出欠をCSVで保存")).toHaveCount(0);
  expect(eventRequests).toEqual([]);

  await tabs.getByRole("button", { name: "イベント管理" }).click();
  await page
    .getByRole("combobox", { name: "シリーズ", exact: true })
    .selectOption({ label: "架空の勉強会" });
  const eventDate = page.getByLabel("出席を見る日付");
  await expect(eventDate).toHaveValue(today);
  await expect(page.getByText("この日の出席者はいません。")).toBeVisible();
  await eventDate.fill(first);
  const everyone = page.getByRole("list", {
    name: "架空の勉強会の出席者",
    exact: true,
  });
  await expect(everyone.getByRole("listitem")).toHaveCount(3);
  const outside = everyone.getByRole("listitem").filter({ hasText: "社員B" });
  await expect(outside).toContainText("基盤開発課");
  await expect(outside.locator("time")).toHaveText("10:15:00");
  await expect(
    everyone.getByRole("listitem").filter({ hasText: "社員D" }),
  ).toContainText("品質保証部");
  await expect(
    everyone.getByRole("listitem").filter({ hasText: "社員D" }),
  ).toContainText("営業企画部");
  expect(eventRequests).toContain("/api/v1/event-attendance/occurrences/" + id);
  const downloadButton = button(page, "この日の出欠をCSVで保存");
  const downloaded = page.waitForEvent("download");
  await downloadButton.click();
  const csv = await downloaded;
  expect(csv.suggestedFilename()).toBe(
    "event-attendance-" + id + "-" + first.replaceAll("-", "") + ".csv",
  );
  const bytes = await readFile(await csv.path());
  expect([...bytes.subarray(0, 3)]).toEqual([0xef, 0xbb, 0xbf]);
  const rows = bytes.toString("utf8").split("\r\n");
  expect(rows[0]).toBe("\uFEFF区分,氏名,所属,受付時刻");
  expect(rows).toContain("出席,社員B,基盤開発課," + first + " 10:15:00");
  expect(rows).toContain("欠席,社員C,西日本営業課,");
  await expect(everyone.getByRole("listitem")).toHaveCount(3);
  await expect(everyone.getByText("社員C", { exact: true })).toHaveCount(0);

  await eventDate.fill(second);
  await expect(everyone.getByRole("listitem")).toHaveCount(1);
  await expect(everyone.getByText("社員C", { exact: true })).toBeVisible();
  await expect(everyone.getByText("社員B", { exact: true })).toHaveCount(0);
  const order = page.getByRole("combobox", { name: "開催回の並べ替え" });
  const occurrences = page.getByRole("combobox", {
    name: "開催回",
    exact: true,
  });
  await expect(occurrences.locator("option").first()).toContainText(
    "架空の勉強会",
  );
  await order.selectOption("oldest");
  await expect(occurrences.locator("option").first()).toContainText("準備回");
  await occurrences.selectOption({ index: 0 });
  await expect(page.getByText("この日の出席者はいません。")).toBeVisible();

  await tabs.getByRole("button", { name: "出勤管理" }).click();
  await expect(page.getByLabel("対象日")).toHaveValue(first);
  await expect(within.getByRole("listitem")).toHaveCount(2);
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
});

test("a series download uses the selected series and preserves Japanese and the BOM", async ({
  page,
}) => {
  await page.goto(normalLink);
  const { seriesId, otherSeriesId, first, today } = await prepareEvents(page);
  if (!/^[0-9a-f-]{36}$/.test(otherSeriesId))
    throw new Error("Expected a test series ID");
  runDisposableSql(
    `UPDATE event_occurrences SET hidden_at = now() WHERE series_id = '${otherSeriesId}';`,
  );
  await signIn(page, "イベント担当者");
  await button(page, "出欠管理").click();
  const series = page.getByRole("combobox", { name: "シリーズ", exact: true });
  const downloadButton = button(page, "シリーズ全日程の出欠をCSVで保存");
  await series.selectOption({ label: "架空の勉強会" });
  const filePromise = page.waitForEvent("download");
  await downloadButton.click();
  const file = await filePromise;
  expect(file.suggestedFilename()).toBe(
    "event-attendance-series-" + seriesId + ".csv",
  );
  const bytes = await readFile(await file.path());
  expect([...bytes.subarray(0, 3)]).toEqual([0xef, 0xbb, 0xbf]);
  expect(bytes.toString("utf8")).toContain(
    first +
      "," +
      today +
      ",1,架空の勉強会," +
      first +
      ",出席,社員B,基盤開発課," +
      first +
      " 10:15:00\r\n",
  );
  expect(bytes.toString("utf8")).not.toContain("別のシリーズ");

  await series.selectOption({ label: "別のシリーズ" });
  await expect(page.getByText("表示できる開催回はありません。")).toBeVisible();
  await expect(downloadButton).toHaveCount(1);
  const otherPromise = page.waitForEvent("download");
  await downloadButton.click();
  const other = await otherPromise;
  expect(other.suggestedFilename()).toBe(
    "event-attendance-series-" + otherSeriesId + ".csv",
  );
  const otherCsv = await readFile(await other.path(), "utf8");
  expect(otherCsv).toContain("別のシリーズ");
  expect(otherCsv).not.toContain("架空の勉強会");
});

test("the organizer-only account has no team scope and only event organizers can open the company-wide view", async ({
  page,
}) => {
  await page.goto(normalLink);
  const roleCases = [
    { label: "法人営業部長", user: "manager", team: true, events: false },
    { label: "イベント担当者", user: "organizer", team: false, events: true },
    { label: "管理者", user: "admin", team: false, events: false },
    { label: "社員A", user: "a", team: false, events: false },
  ];
  for (const role of roleCases) {
    await signIn(page, role.label);
    const headers = { "X-Demo-Employee": role.user };
    expect((await page.request.get(catalog, { headers })).status()).toBe(
      role.events ? 200 : 403,
    );
    expect((await page.request.get(team, { headers })).status()).toBe(
      role.team ? 200 : 403,
    );
    const exportPath =
      "/api/v1/event-attendance/occurrences/00000000-0000-4000-8000-000000000099/export?date=" +
      tokyoDate();
    expect((await page.request.get(exportPath, { headers })).status()).toBe(
      role.events ? 404 : 403,
    );
    expect(
      (
        await page.request.get(
          catalog + "/00000000-0000-4000-8000-000000000099/export",
          { headers },
        )
      ).status(),
    ).toBe(role.events ? 404 : 403);

    if (role.events || role.team) {
      await button(page, "出欠管理").click();
      const tabs = page.getByRole("navigation", { name: "出欠管理の機能" });
      await expect(tabs.getByRole("button", { name: "出勤管理" })).toHaveCount(
        role.team ? 1 : 0,
      );
      await expect(
        tabs.getByRole("button", { name: "イベント管理" }),
      ).toHaveCount(role.events ? 1 : 0);
      if (role.events) {
        await expect(
          page.getByText("イベントシリーズはまだありません。"),
        ).toBeVisible();
        expect(
          (await page.request.get(adminEvents, { headers })).status(),
        ).toBe(403);
      }
    } else {
      await expect(button(page, "出欠管理")).toHaveCount(0);
    }
    await expect(button(page, "イベント作成・QR管理")).toHaveCount(
      role.user === "admin" ? 1 : 0,
    );
    await button(page, "社員を切り替える").click();
  }
});
