import { dateLabel } from "../src/calendar";
import {
  expect,
  limitedAccess,
  limitedOrigin,
  normalLink,
  origin,
  test,
} from "./support";

const events = "/api/v1/admin/events";
const occurrences =
  "/api/v1/admin/event-series/00000000-0000-4000-8000-000000000099/events";

test("administrator creates a series with its first occurrence and adds another occurrence", async ({
  page,
}) => {
  await page.goto(normalLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  const eventsTab = page.getByRole("button", {
    name: "イベント作成・QR管理",
    exact: true,
  });
  await eventsTab.click();
  await expect(
    page.getByText("イベントシリーズはまだありません。"),
  ).toBeVisible();

  const create = page.getByRole("form", { name: "シリーズと第1回を作成" });
  await create
    .getByLabel("シリーズ名（第1回の名前にも使います）")
    .fill("月例勉強会");
  await create.getByLabel("開始日").fill("2099-12-12");
  await create
    .getByRole("button", { name: "シリーズを作成", exact: true })
    .click();
  await expect(page.getByText("シリーズと第1回を作成しました。")).toBeVisible();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name: "月例勉強会", exact: true })
    .click();
  const list = page.getByRole("list", {
    name: "月例勉強会の開催回",
    exact: true,
  });
  await expect(list.getByRole("listitem")).toHaveCount(1);
  await expect(
    list.getByRole("button", {
      name: "開催回の詳細を表示 第1回 月例勉強会",
    }),
  ).toContainText(dateLabel("2099-12-12"));
  await expect(list.getByText("開催前", { exact: true })).toBeVisible();

  await page.getByRole("button", { name: "シリーズ一覧へ戻る" }).click();
  await page
    .getByRole("button", { name: "このシリーズに開催回を追加" })
    .click();
  const add = page.getByRole("form", { name: "「月例勉強会」に開催回を追加" });
  await add.getByLabel("開催回名").fill("準備会");
  await add.getByLabel("開始日").fill("2099-12-05");
  await add.getByLabel("終了日（任意）").fill("2099-12-07");
  await add.getByRole("button", { name: "開催回を追加", exact: true }).click();
  await expect(page.getByText("開催回を追加しました。")).toBeVisible();
  await expect(list.getByRole("listitem")).toHaveCount(2);
  await expect(list.getByRole("listitem").first()).toContainText("準備会");
  await expect(
    list.getByRole("button", {
      name: "開催回の詳細を表示 第2回 準備会",
    }),
  ).toContainText(dateLabel("2099-12-07"));
  await page.reload();
  await eventsTab.click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name: "月例勉強会", exact: true })
    .click();
  await expect(list.getByRole("listitem").first()).toContainText("準備会");
  await expect(list.getByRole("listitem").last()).toContainText("月例勉強会");
  await page.setViewportSize({ width: 360, height: 800 });
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(360);
});

test("event management is hidden and rejected for non-admins and LAN users", async ({
  page,
}) => {
  await page.goto(normalLink);
  const eventsTab = page.getByRole("button", {
    name: "イベント作成・QR管理",
    exact: true,
  });
  for (const [name, key] of [
    ["社員A", "a"],
    ["法人営業部長", "manager"],
  ]) {
    await page.getByRole("button", { name, exact: true }).click();
    await expect(
      page.getByRole("heading", { name: "今日の出社" }),
    ).toBeVisible();
    await expect(eventsTab).toHaveCount(0);
    const headers = { Origin: origin, "X-Demo-Employee": key };
    const data = { name: "保護対象", startDate: "2099-12-12" };
    expect((await page.request.get(events, { headers })).status()).toBe(403);
    expect((await page.request.post(events, { headers, data })).status()).toBe(
      403,
    );
    await page.getByRole("button", { name: "社員を切り替える" }).click();
  }

  await page.goto(
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
  );
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
  await expect(eventsTab).toHaveCount(0);
  const headers = { Origin: limitedOrigin, "X-Demo-Employee": "admin" };
  const data = { name: "外部から登録不可", startDate: "2099-12-12" };
  expect(
    (await page.request.get(limitedOrigin + events, { headers })).status(),
  ).toBe(404);
  expect(
    (
      await page.request.post(limitedOrigin + events, { headers, data })
    ).status(),
  ).toBe(404);
  expect(
    (
      await page.request.post(limitedOrigin + occurrences, { headers, data })
    ).status(),
  ).toBe(404);
});
