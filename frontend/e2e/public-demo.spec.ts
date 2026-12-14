import { expect, test } from "@playwright/test";

test.use({ viewport: { width: 1440, height: 1000 } });

test("browser QR, pending hire, organization sync and mock delivery", async ({
  page,
}) => {
  await page.goto("/");
  await page.getByRole("button", { name: "管理者", exact: true }).click();

  await page.getByRole("button", { name: "出社打刻用QR" }).click();
  await page.getByRole("button", { name: "QRを初回発行" }).click();
  await expect(
    page.getByRole("img", { name: "掲示用の出社打刻QR" }),
  ).toBeVisible();

  const officePopupPromise = page.context().waitForEvent("page");
  await page
    .getByRole("button", { name: "ブラウザーで架空の新入社員としてQRを開く" })
    .click();
  const officePopup = await officePopupPromise;
  await expect(officePopup.getByText("出社を記録しました")).toBeVisible();
  await officePopup.getByRole("button", { name: "月別履歴" }).click();
  await expect(officePopup.getByText(/1日分の打刻/)).toBeVisible();

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "組織同期・模擬送信" }).click();
  await page.getByRole("button", { name: "前日分の架空打刻を用意" }).click();
  await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
  await expect(page.getByText("要求に含めた行: 0件")).toBeVisible();
  await expect(page.getByText(/社員コード未確定で保留: 2件/)).toBeVisible();
  await page.getByRole("button", { name: "架空の月初名簿を同期" }).click();
  await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
  await expect(page.getByText("要求に含めた行: 2件")).toBeVisible();
  await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
  await expect(page.getByText("要求に含めた行: 0件")).toBeVisible();
});

test("event QR, attendance CSV and isolated browser workspace", async ({
  page,
  browser,
}) => {
  await page.goto("/");
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "イベント作成・QR管理" }).click();
  await page.getByRole("button", { name: "QRを表示・管理" }).click();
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

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page
    .getByRole("button", { name: "イベント担当者", exact: true })
    .click();
  await page.getByRole("button", { name: "出欠管理" }).click();
  await page.getByRole("button", { name: "イベント管理" }).click();
  await expect(page.getByText("社員A", { exact: true })).toBeVisible();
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
    await isolatedPage.goto("/");
    await isolatedPage
      .getByRole("button", { name: "社員A", exact: true })
      .click();
    await expect(
      isolatedPage.getByText("未打刻", { exact: true }),
    ).toBeVisible();
    await expect(
      isolatedPage.getByRole("button", { name: "権限管理" }),
    ).toHaveCount(0);
  } finally {
    await isolatedContext.close();
  }
});

test("team visibility, access reconciliation and QR print", async ({
  page,
}) => {
  await page.goto("/");
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "入館照合" }).click();
  const accessCsvPromise = page.waitForEvent("download");
  await page
    .getByRole("button", { name: "架空の入館CSVをダウンロード" })
    .click();
  const accessCsv = await accessCsvPromise;
  const accessCsvPath = await accessCsv.path();
  await page.getByLabel("入館履歴CSV").setInputFiles(accessCsvPath!);
  await page.getByRole("button", { name: "CSVを取り込む" }).click();
  await expect(page.getByText(/取込: 4行/)).toBeVisible();

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "法人営業部長", exact: true }).click();
  await page.getByRole("button", { name: "出欠管理" }).click();
  await expect(page.getByText("社員A", { exact: true })).toBeVisible();
  await expect(page.getByText("社員B", { exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "入館照合" }).click();
  await expect(
    page.getByText("入館記録あり・打刻なし", { exact: true }),
  ).toBeVisible();
  await expect(page.getByText("社員A", { exact: true })).toBeVisible();
  await expect(page.getByText("社員B", { exact: true })).toHaveCount(0);

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "出社打刻用QR" }).click();
  await page.getByRole("button", { name: "QRを初回発行" }).click();
  await page.getByRole("button", { name: "印刷デザインを開く" }).click();
  await expect(page.getByRole("img", { name: "印刷プレビュー" })).toBeVisible();
  await page.getByRole("button", { name: "印刷設定を保存" }).click();
  await expect(page.getByText("印刷設定を保存しました。")).toBeVisible();
  const pngPromise = page.waitForEvent("download");
  await page.getByRole("button", { name: "印刷用PNGをダウンロード" }).click();
  const png = await pngPromise;
  expect(png.suggestedFilename()).toMatch(/\.png$/i);
});
