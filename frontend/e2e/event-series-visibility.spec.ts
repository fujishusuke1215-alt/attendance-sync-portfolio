import { readFile } from "node:fs/promises";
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

const seriesPath = "/api/v1/admin/event-series/";
const occurrencePath = "/api/v1/admin/event-occurrences/";

function button(page: Page, name: string) {
  return page.getByRole("button", { name, exact: true });
}

test("hiding a series revokes its posters, keeps CSV access, and restores only individually visible occurrences", async ({
  page,
  browser,
}) => {
  await page.goto(normalLink);
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  const headers = { Origin: origin, "X-Demo-Employee": "admin" };
  const startDate = tokyoDate();
  const created = await page.request.post("/api/v1/admin/events", {
    headers,
    data: { name: "シリーズ非表示の実習", startDate },
  });
  expect(created.status()).toBe(201);
  const { id, occurrences } = (await created.json()) as {
    id: string;
    occurrences: { id: string }[];
  };
  for (const name of ["個別に隠す回", "3番目の回"]) {
    const result = await page.request.post(seriesPath + id + "/events", {
      headers,
      data: { name, startDate },
    });
    expect(result.status()).toBe(201);
  }
  await button(page, "イベント作成・QR管理").click();
  const series = page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("listitem")
    .filter({
      has: page.getByRole("button", {
        name: "シリーズ非表示の実習",
        exact: true,
      }),
    });
  const occurrenceList = page.getByRole("list", {
    name: "シリーズ非表示の実習の開催回",
  });
  await series
    .getByRole("button", { name: "シリーズ非表示の実習", exact: true })
    .click();
  const firstRow = occurrenceList
    .getByRole("listitem")
    .filter({ hasText: "第1回" });
  const secondRow = occurrenceList
    .getByRole("listitem")
    .filter({ hasText: "第2回" });
  const qrPath = occurrencePath + occurrences[0].id + "/qr";
  async function poster(revision: string) {
    await firstRow.getByRole("button", { name: "QRを表示・管理" }).click();
    const panel = page.getByRole("region", { name: "この回の出席用QRコード" });
    await panel.getByRole("button", { name: "イベントQRを初回発行" }).click();
    await expect(
      panel.getByText("発行番号 " + revision, { exact: false }),
    ).toBeVisible();
    const response = await page.request.get(qrPath, { headers });
    expect(response.status()).toBe(200);
    const { current } = (await response.json()) as {
      current: { url: string; revision: string };
    };
    const url = new URL(current.url);
    const phoneUrl = limitedOrigin + url.pathname + url.hash;
    await panel.getByRole("button", { name: "QR管理を閉じる" }).click();
    await button(page, "開催回一覧へ戻る").click();
    return { ...current, phoneUrl };
  }
  const initial = await poster("1");
  expect(initial.revision).toBe("1");

  const phone = await browser.newContext({
    viewport: { width: 390, height: 844 },
  });
  const organizer = await browser.newContext();
  try {
    const employee = await phone.newPage();
    await employee.goto(
      limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
    );
    await chooseDemoAccount(employee, "社員A");
    await employee.goto(initial.phoneUrl);
    const receipt = employee.getByRole("region", { name: "イベント出席受付" });
    await expect(receipt).toContainText("イベントの出席を記録しました");
    const time = (await receipt.locator("time").getAttribute("datetime"))!;

    await secondRow.getByRole("button", { name: "非表示にする" }).click();
    await secondRow.getByRole("button", { name: "非表示を確定" }).click();
    await expect(secondRow).toHaveCount(0);
    await button(page, "シリーズ一覧へ戻る").click();
    await series
      .getByRole("button", { name: "シリーズを非表示にする" })
      .click();
    const confirm = series.getByRole("group", { name: "非表示の確認" });
    await expect(confirm).toContainText("配下の開催回が一覧から消え");
    await expect(confirm).toContainText("発行済みのイベントQRが失効");
    await expect(confirm).toContainText("出欠記録は全日程CSVに残ります");
    await confirm.getByRole("button", { name: "非表示を確定" }).click();
    await expect(series).toHaveCount(0);
    await employee.goto(initial.phoneUrl);
    await expect(receipt.getByRole("alert")).toContainText("このQRは無効です");

    const viewer = await organizer.newPage();
    await viewer.goto(normalLink);
    await chooseDemoAccount(viewer, "イベント担当者");
    await button(viewer, "出欠管理").click();
    const seriesSelect = viewer.getByRole("combobox", {
      name: "シリーズ",
      exact: true,
    });
    await expect(seriesSelect.locator("option:checked")).toHaveText(
      "シリーズ非表示の実習（非表示）",
    );
    await expect(
      viewer.getByRole("combobox", { name: "開催回", exact: true }),
    ).toHaveCount(0);
    await expect(button(viewer, "この日の出欠をCSVで保存")).toHaveCount(0);
    const pending = viewer.waitForEvent("download");
    await button(viewer, "シリーズ全日程の出欠をCSVで保存").click();
    const download = await pending;
    expect(download.suggestedFilename()).toBe(
      `event-attendance-series-${id}.csv`,
    );
    const contents = await readFile(await download.path(), "utf8");
    expect(contents).toContain(
      `,1,シリーズ非表示の実習,${startDate},出席,社員A,東日本営業課,`,
    );
    expect(contents).toContain(
      `,2,個別に隠す回,${startDate},欠席,社員A,東日本営業課,\r\n`,
    );
    expect(contents).toContain(`,3,3番目の回,${startDate},`);

    await button(page, "非表示のシリーズ").click();
    const hidden = page
      .getByRole("list", { name: "非表示のシリーズ" })
      .getByRole("listitem")
      .filter({ hasText: "シリーズ非表示の実習" });
    await hidden.getByRole("button", { name: "シリーズを復元する" }).click();
    const restore = hidden.getByRole("group", { name: "復元の確認" });
    await expect(restore).toContainText("個別に非表示にしていない開催回");
    await restore.getByRole("button", { name: "復元を確定" }).click();
    await expect(hidden).toHaveCount(0);
    await button(page, "通常の開催回").click();
    await page
      .getByRole("region", { name: "イベントシリーズ" })
      .getByRole("button", { name: "シリーズ非表示の実習", exact: true })
      .click();
    await expect(firstRow).toContainText("開催期間中");
    await expect(secondRow).toHaveCount(0);
    await expect(occurrenceList).toContainText("第3回");
    await employee.goto(initial.phoneUrl);
    await expect(receipt.getByRole("alert")).toContainText("このQRは無効です");
    const replacement = await poster("2");
    expect(replacement.revision).toBe("2");
    expect(replacement.url).not.toBe(initial.url);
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

test("stale forms explain that the series must be restored before modifying it", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.goto(normalLink);
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  const headers = { Origin: origin, "X-Demo-Employee": "admin" };
  const name = "復元後に操作するシリーズ";
  const startDate = tokyoDate();
  const response = await page.request.post("/api/v1/admin/events", {
    headers,
    data: { name, startDate },
  });
  expect(response.status()).toBe(201);
  const { id } = (await response.json()) as { id: string };
  const second = await page.request.post(seriesPath + id + "/events", {
    headers,
    data: { name: "個別に非表示の開催回", startDate },
  });
  expect(second.status()).toBe(201);
  const { id: secondId } = (await second.json()) as { id: string };
  expect(
    (
      await page.request.post(occurrencePath + secondId + "/hide", { headers })
    ).status(),
  ).toBe(200);

  await button(page, "イベント作成・QR管理").click();
  await button(page, "このシリーズに開催回を追加").click();
  await button(page, "シリーズ名を編集").click();
  await button(page, "非表示にする").click();
  const add = page.getByRole("form", {
    name: "「" + name + "」に開催回を追加",
  });
  const rename = page.getByRole("form", { name: "シリーズ名の編集" });
  const hide = page.getByRole("group", { name: "非表示の確認" });
  await add.getByLabel("開催回名").fill("古いフォームから追加");
  await rename.getByLabel("シリーズ名").fill("古いフォームから改名");
  expect(
    (await page.request.post(seriesPath + id + "/hide", { headers })).status(),
  ).toBe(200);
  for (const [form, action] of [
    [add, "開催回を追加"],
    [rename, "変更を保存"],
    [hide, "非表示を確定"],
  ] as const) {
    const save = form.getByRole("button", { name: action, exact: true });
    await save.click();
    await expect(form.getByRole("alert")).toContainText(
      "先に「非表示のシリーズ」からシリーズを復元",
    );
    await expect(save).toBeDisabled();
  }

  await button(page, "非表示の開催回").click();
  await expect(button(page, "復元する")).toHaveCount(0);
  await expect(page.getByText("非表示の開催回はありません。")).toBeVisible();
  await button(page, "非表示のシリーズ").click();
  await expect(button(page, "シリーズを復元する")).toBeVisible();
  await expect(button(page, "シリーズ名を編集")).toHaveCount(0);
  await expect(button(page, "このシリーズに開催回を追加")).toHaveCount(0);
  await expect(button(page, "開催回を編集")).toHaveCount(0);
  await button(page, "シリーズを復元する").click();
  await button(page, "復元を確定").click();
  await expect(page.getByText("シリーズを復元しました。")).toBeVisible();
  await button(page, "通常の開催回").click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name, exact: true })
    .click();
  await expect(button(page, "このシリーズに開催回を追加")).toBeEnabled();
  await expect(button(page, "シリーズ名を編集")).toBeEnabled();
  await expect(button(page, "非表示にする")).toBeEnabled();
  const visible = page.getByRole("list", { name: name + "の開催回" });
  await expect(visible).toContainText("第1回");
  await expect(visible).not.toContainText("第2回");
  await button(page, "非表示の開催回").click();
  await expect(
    page.getByText("個別に非表示の開催回", { exact: true }),
  ).toBeVisible();
  await button(page, "復元する").click();
  await button(page, "復元を確定").click();
  await expect(page.getByText("開催回を復元しました。")).toBeVisible();
  await button(page, "通常の開催回").click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name, exact: true })
    .click();
  const restored = visible.getByRole("listitem").filter({ hasText: "第2回" });
  await restored.getByRole("button", { name: "開催回を編集" }).click();
  const edit = restored.getByRole("form", { name: "開催回の編集" });
  await edit.getByLabel("開催回名").fill("復元後の開催回名");
  await edit.getByRole("button", { name: "変更を保存" }).click();
  await expect(restored).toContainText("復元後の開催回名");
});

test("series visibility administration is forbidden for organizers and blocked on the LAN", async ({
  page,
}) => {
  const id = "00000000-0000-4000-8000-000000000099";
  const check = async (base: string, employee: string, status: number) => {
    const headers = { Origin: base, "X-Demo-Employee": employee };
    expect(
      (
        await page.request.get(base + seriesPath + "hidden", { headers })
      ).status(),
    ).toBe(status);
    for (const action of ["hide", "restore"]) {
      expect(
        (
          await page.request.post(base + seriesPath + id + "/" + action, {
            headers,
          })
        ).status(),
      ).toBe(status);
    }
  };
  await page.goto(normalLink);
  await button(page, "イベント担当者").click();
  await expect(page.locator(".identity strong")).toHaveText("イベント担当者");
  await expect(button(page, "イベント作成・QR管理")).toHaveCount(0);
  await check(origin, "organizer", 403);
  await page.goto(
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
  );
  await button(page, "管理者").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  await expect(button(page, "イベント作成・QR管理")).toHaveCount(0);
  await check(limitedOrigin, "admin", 404);
});
