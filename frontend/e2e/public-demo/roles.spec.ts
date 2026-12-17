import { expect } from "@playwright/test";
import {
  test,
  beginFreshWorkspace,
  chooseAccount,
  closeIsolatedBrowser,
  resetWorkspace,
  switchAccount,
} from "./workspace";

test("seeded accounts have their own current and previous month histories after reset", async ({
  page,
}, testInfo) => {
  test.setTimeout(90000);
  await beginFreshWorkspace(page);
  for (let round = 0; round < 2; round++) {
    for (const name of [
      "管理者",
      "閲覧範囲付き管理者",
      "法人営業部長兼イベント担当者",
    ]) {
      await chooseAccount(page, name);
      await page.getByRole("button", { name: "月別履歴", exact: true }).click();
      const records = page
        .getByRole("list", { name: "月内の打刻" })
        .locator("li");
      await expect(records.first()).toBeVisible();
      if (name === "閲覧範囲付き管理者" && round === 0) {
        await page.screenshot({
          path: testInfo.outputPath("review-admin-current.png"),
          fullPage: true,
        });
      }
      await page.getByRole("button", { name: "前の月" }).click();
      await expect(records.nth(1)).toBeVisible();
      await page.getByRole("button", { name: "社員を切り替える" }).click();
    }
    await chooseAccount(page, "架空の新入社員");
    await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
    await page.getByRole("button", { name: "月別履歴", exact: true }).click();
    await expect(page.getByText("この月の打刻はありません。")).toBeVisible();
    await page.getByRole("button", { name: "社員を切り替える" }).click();
    if (round === 0) {
      await resetWorkspace(page);
      await expect(
        page.getByRole("heading", { name: "出社ノートを試す" }),
      ).toBeVisible();
      await page.screenshot({
        path: testInfo.outputPath("review-after-reset.png"),
        fullPage: true,
      });
    }
  }
});

test("organizer starts with a populated event and keeps the selected date across tabs", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "法人営業部長兼イベント担当者");
  await page.getByRole("button", { name: "出欠管理" }).click();
  await page.getByRole("button", { name: "イベント管理" }).click();
  await expect(
    page.getByRole("heading", { name: "今日の品質レビュー会" }),
  ).toBeVisible();
  const attendees = page.getByRole("list", {
    name: "今日の品質レビュー会の出席者",
  });
  await expect(attendees.locator("li").nth(2)).toBeVisible();
  await expect(
    attendees.getByText("品質保証メンバーA", { exact: true }),
  ).toBeVisible();
  await page.getByRole("button", { name: "出勤管理" }).click();
  const scoped = page.getByRole("list", {
    name: "今日の品質レビュー会の出席者",
  });
  await expect(scoped.getByText("社員A", { exact: true })).toBeVisible();
  await expect(
    scoped.getByText("品質保証メンバーA", { exact: true }),
  ).toHaveCount(0);
  await page.getByRole("button", { name: "イベント管理" }).click();
  const multi = await page
    .getByRole("option", { name: /複数日開催の設計会/ })
    .getAttribute("value");
  await page.getByRole("combobox").last().selectOption(multi!);
  const day = page.getByLabel("出席を見る日付");
  const firstDay = await day.getAttribute("min");
  await day.fill(firstDay!);
  await page.getByRole("button", { name: "出勤管理" }).click();
  await page.getByRole("button", { name: "イベント管理" }).click();
  await expect(day).toHaveValue(firstDay!);
  await expect(
    page.getByRole("heading", { name: "複数日開催の設計会" }),
  ).toBeVisible();
});

test("event QR, attendance CSV and isolated browser workspace", async ({
  page,
  browser,
}) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "管理者");
  await page.getByRole("button", { name: "イベント作成・QR管理" }).click();
  await page
    .getByRole("button", { name: "架空の月例イベント", exact: true })
    .click();
  await page
    .getByRole("button", {
      name: /開催回の詳細を表示 第1回 ブラウザーデモ開催回/,
    })
    .click();
  await page.getByRole("button", { name: "イベントQRを初回発行" }).click();

  const eventPopupPromise = page.context().waitForEvent("page");
  await page
    .getByRole("button", { name: "ブラウザーで社員Aとして受付する" })
    .click();
  const eventPopup = await eventPopupPromise;
  await expect(
    eventPopup.getByText("イベントの出席を記録しました"),
  ).toBeVisible();
  await eventPopup.close();

  await expect(page).toHaveURL(/\/demo\/start$/);
  await switchAccount(page, "イベント担当者");
  await page.getByRole("button", { name: "出欠管理" }).click();
  await page.getByRole("button", { name: "イベント管理" }).click();
  await page
    .getByLabel("シリーズ")
    .selectOption({ label: "架空の月例イベント" });
  const occurrenceSelect = page.getByRole("combobox").last();
  await expect(occurrenceSelect.locator("option")).toHaveCount(1);
  await occurrenceSelect.selectOption({ index: 0 });
  const eventAttendees = page.getByRole("list", {
    name: "ブラウザーデモ開催回の出席者",
  });
  await expect(
    eventAttendees.getByText("社員A", { exact: true }),
  ).toBeVisible();
  const seriesCsvPromise = page.waitForEvent("download");
  await page.getByRole("button", { name: "全日程のCSVダウンロード" }).click();
  const seriesCsv = await seriesCsvPromise;
  expect(seriesCsv.suggestedFilename()).toMatch(/\.csv$/i);

  const isolatedContext = await browser.newContext({
    baseURL: process.env.ATTENDANCE_TEST_ORIGIN,
    viewport: { width: 390, height: 844 },
  });
  try {
    const isolatedPage = await isolatedContext.newPage();
    await isolatedPage.goto("/demo/start");
    await chooseAccount(isolatedPage, "架空の新入社員");
    await expect(
      isolatedPage.getByText("未打刻", { exact: true }),
    ).toBeVisible();
    await expect(
      isolatedPage.getByRole("button", { name: "権限管理" }),
    ).toHaveCount(0);
  } finally {
    await closeIsolatedBrowser(isolatedContext);
  }
});

test("team visibility, access reconciliation and QR print", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "閲覧範囲付き管理者");
  await page.getByRole("button", { name: "入館照合" }).click();
  await page.getByRole("button", { name: "照合する" }).click();
  await page.getByRole("button", { name: /すべて/ }).click();
  const accessResults = page.getByRole("region", {
    name: "打刻と入館の照合結果",
  });
  await expect(
    accessResults.getByText("打刻が初回入館より1分以上早い", { exact: true }),
  ).toBeVisible();
  await expect(
    accessResults.getByText("一致", { exact: true }).first(),
  ).toBeVisible();
  await expect(
    accessResults.getByText("入館記録あり・打刻なし", { exact: true }).first(),
  ).toBeVisible();
  await expect(
    accessResults.getByText("打刻あり・入館記録なし", { exact: true }).first(),
  ).toBeVisible();
  await expect(accessResults.getByText("社員B", { exact: true })).toHaveCount(
    0,
  );

  await switchAccount(page, "管理者");
  await page.getByRole("button", { name: "入館照合" }).click();
  await expect(page.getByText(/照合結果を閲覧するには/)).toBeVisible();

  const accessCsvPromise = page.waitForEvent("download");
  await page
    .getByRole("button", { name: "架空の入館CSVをダウンロード" })
    .click();
  const accessCsv = await accessCsvPromise;
  const accessCsvPath = await accessCsv.path();
  await page.getByLabel("入館履歴CSV").setInputFiles(accessCsvPath!);
  await page.getByRole("button", { name: "CSVを取り込む" }).click();
  await expect(page.getByText(/取込: 7行/)).toBeVisible();

  await switchAccount(page, "閲覧範囲付き管理者");
  await page.getByRole("button", { name: "入館照合" }).click();
  await page.getByRole("button", { name: "照合する" }).click();
  await page.getByRole("button", { name: /すべて/ }).click();
  const importedResults = page.getByRole("region", {
    name: "打刻と入館の照合結果",
  });
  await expect(
    importedResults.getByText("品質保証メンバーA", { exact: true }).first(),
  ).toBeVisible();
  for (const label of [
    "一致",
    "打刻が初回入館より1分以上早い",
    "入館記録あり・打刻なし",
    "打刻あり・入館記録なし",
  ]) {
    await expect(
      importedResults.getByText(label, { exact: true }).first(),
    ).toBeVisible();
  }
  await expect(importedResults.getByText("社員B", { exact: true })).toHaveCount(
    0,
  );

  await switchAccount(page, "閲覧範囲付き管理者");
  await page.getByRole("button", { name: "出欠管理" }).click();
  const teamAttendance = page.getByRole("list", {
    name: "担当メンバーの出勤状況",
  });
  await expect(
    teamAttendance.getByText("品質保証メンバーA", { exact: true }),
  ).toBeVisible();
  await expect(
    teamAttendance.getByText("品質保証メンバーF", { exact: true }),
  ).toBeVisible();
  await expect(teamAttendance.getByText("社員B", { exact: true })).toHaveCount(
    0,
  );

  await switchAccount(page, "法人営業部長");
  await page.getByRole("button", { name: "出欠管理" }).click();
  const managerAttendance = page.getByRole("list", {
    name: "担当メンバーの出勤状況",
  });
  await expect(
    managerAttendance.getByText("社員A", { exact: true }),
  ).toBeVisible();
  await expect(
    managerAttendance.getByText("社員B", { exact: true }),
  ).toHaveCount(0);
  await expect(
    managerAttendance.getByText("社員C", { exact: true }),
  ).toBeVisible();

  await switchAccount(page, "管理者");
  await page.getByRole("button", { name: "出社打刻用QR" }).click();
  await page.getByRole("button", { name: "QRを初回発行" }).click();
  await page.getByRole("button", { name: "印刷デザインを開く" }).click();
  await expect(page.getByRole("img", { name: "印刷プレビュー" })).toBeVisible();
  await expect(page.getByLabel("使用する背景")).toContainText("若葉のパターン");
  await page.getByRole("button", { name: "印刷設定を保存" }).click();
  await expect(
    page.getByText("印刷設定を保存しました。", { exact: true }),
  ).toBeVisible();
  const pngPromise = page.waitForEvent("download");
  await page.getByRole("button", { name: "印刷用PNGをダウンロード" }).click();
  const png = await pngPromise;
  expect(png.suggestedFilename()).toMatch(/\.png$/i);
});
