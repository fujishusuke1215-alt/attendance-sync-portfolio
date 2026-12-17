import { expect } from "@playwright/test";
import {
  test,
  beginFreshWorkspace,
  chooseAccount,
  resetWorkspace,
  switchAccount,
} from "./workspace";

test("pending hire, organization sync and mock delivery", async ({ page }) => {
  test.setTimeout(90_000);
  await beginFreshWorkspace(page);
  for (let round = 0; round < 2; round++) {
    await chooseAccount(page, "管理者");

    await page.getByRole("button", { name: "出社打刻用QR" }).click();
    await page.getByRole("button", { name: "QRを初回発行" }).click();
    await expect(
      page.getByRole("img", { name: "掲示用の出社打刻QR" }),
    ).toBeVisible();

    const firstCheckIn = page
      .context()
      .waitForEvent(
        "response",
        (r) =>
          r.request().method() === "POST" &&
          new URL(r.url()).pathname === "/api/v1/me/check-ins",
      );
    const officePopupPromise = page.context().waitForEvent("page");
    await page
      .getByRole("button", { name: "ブラウザーで架空の新入社員としてQRを開く" })
      .click();
    const officePopup = await officePopupPromise;
    await expect(officePopup.getByText("出社を記録しました")).toBeVisible();
    await officePopup
      .getByRole("button", { name: "月別履歴", exact: true })
      .click();
    await expect(officePopup.getByText(/1日分の打刻/)).toBeVisible();
    const { date, checkedAt } = await (await firstCheckIn).json();
    await officePopup.close();

    await expect(page).toHaveURL(/\/demo\/start$/);
    await switchAccount(page, "架空の新入社員");
    await expect(page.getByText("打刻済み", { exact: true })).toBeVisible();
    await switchAccount(page, "管理者");
    await page.getByRole("button", { name: "組織同期・模擬送信" }).click();
    await page.getByRole("button", { name: "前日分の架空打刻を用意" }).click();
    await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
    await expect(page.getByText("要求に含めた行: 0件")).toBeVisible();
    await expect(page.getByText("送信試行: 0件")).toBeVisible();
    await expect(page.getByText(/社員コード未確定で保留: 2件/)).toBeVisible();
    await page.getByRole("button", { name: "架空の月初名簿を同期" }).click();
    await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
    await expect(page.getByText("要求に含めた行: 2件")).toBeVisible();
    await expect(page.getByText("送信試行: 2件")).toBeVisible();
    await expect(page.getByText("受理: 2件")).toBeVisible();
    await expect(page.getByText("模擬送信が完了しました")).toBeVisible();

    await switchAccount(page, "架空の新入社員");
    await page.getByRole("button", { name: "月別履歴", exact: true }).click();
    await expect(
      page.locator('time[datetime="' + checkedAt + '"]'),
    ).toHaveCount(1);
    if (date.endsWith("-01")) {
      await expect(page.getByText(/1日分の打刻/)).toBeVisible();
      await page.getByRole("button", { name: "前の月" }).click();
      await expect(page.getByText(/1日分の打刻/)).toBeVisible();
    } else {
      await expect(page.getByText(/2日分の打刻/)).toBeVisible();
    }
    await switchAccount(page, "管理者");
    await page.getByRole("button", { name: "組織同期・模擬送信" }).click();
    await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
    await expect(page.getByText("要求に含めた行: 0件")).toBeVisible();
    await expect(page.getByText("送信試行: 0件")).toBeVisible();
    await expect(
      page.getByText("追加で送信する打刻はありません"),
    ).toBeVisible();
    if (round === 0) {
      await resetWorkspace(page);
      await expect(
        page.getByRole("heading", { name: "出社ノートを試す" }),
      ).toBeVisible();
    }
  }
});

for (const width of [1440, 390]) {
  test(
    "the guided path can recover a lost batch response with GET only at " +
      width +
      "px",
    async ({ page }, testInfo) => {
      await page.setViewportSize({ width, height: 844 });
      await beginFreshWorkspace(page);
      await page
        .getByRole("button", { name: "新入社員として出社を記録" })
        .click();
      await expect(page.getByText("出社を記録しました")).toBeVisible();
      await page.getByRole("button", { name: "月別履歴を見る" }).click();
      await expect(page.getByText(/1日分の打刻/)).toBeVisible();
      await page.getByRole("button", { name: "社員選択に戻る" }).click();
      const openAdmin = page.getByRole("button", { name: "管理者として開く" });
      // A Playwright click scrolls automatically. Check that the next desktop step is discoverable first.
      if (width === 1440) await expect(openAdmin).toBeInViewport({ ratio: 1 });
      await openAdmin.click();
      await page.getByRole("button", { name: "組織同期・模擬送信" }).click();
      const run = page.getByRole("button", { name: "模擬送信を1回実行" });
      const summary = page.getByRole("status", { name: "模擬送信結果" });
      await page
        .getByRole("button", { name: "前日分の架空打刻を用意" })
        .click();
      await run.click();
      await expect(summary).toContainText("社員コード未確定で保留: 2件");
      await expect(summary).toContainText("送信試行: 0件");
      await page.getByRole("button", { name: "架空の月初名簿を同期" }).click();
      await expect(page.getByText(/1件、社員へ紐付けました/)).toBeVisible();
      let posts = 0;
      let gets = 0;
      await page.route(
        "**/api/v1/admin/demo/attendance-batch",
        async (route) => {
          if (route.request().method() === "GET") gets++;
          else if (++posts === 1) {
            const sent = await route.fetch();
            expect(sent.ok()).toBeTruthy();
            expect((await sent.json()).succeeded).toBe(2);
            await route.abort("failed");
            return;
          }
          await route.continue();
        },
      );
      await run.click();
      await expect(page.getByRole("alert")).toContainText(
        /通信|確認できません/,
      );
      await expect(summary).toHaveCount(0);
      await page.getByRole("button", { name: "最新の送信結果を確認" }).click();
      await expect(summary).toContainText("受理: 2件");
      await expect(page.getByRole("alert")).toHaveCount(0);
      expect([posts, gets]).toEqual([1, 1]);
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= window.innerWidth,
        ),
      ).toBeTruthy();
      await page.screenshot({
        path: testInfo.outputPath("review-delivery-" + width + ".png"),
        fullPage: true,
      });
      await run.click();
      await expect(summary).toContainText("追加で送信する打刻はありません");
      await expect(summary).toContainText("送信試行: 0件");
      expect(posts).toBe(2);
    },
  );
}

test("the latest batch can be checked while busy, without posting another run", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "管理者");
  await page.getByRole("button", { name: "組織同期・模擬送信" }).click();
  await expect(page.getByText(/まだ模擬送信を実行していません/)).toBeVisible();
  let posts = 0,
    gets = 0;
  await page.route("**/api/v1/admin/demo/attendance-batch", async (route) => {
    const response = await route.fetch();
    expect(response.ok()).toBeTruthy();
    const data = await response.json();
    if (route.request().method() === "POST") {
      posts++;
      return route.fulfill({
        response,
        json: { ...data, outcome: "already_running", runId: null },
      });
    }
    if (++gets === 1)
      return route.fulfill({
        response,
        json: { latest: { ...data.latest, outcome: "running" } },
      });
    await route.fulfill({ response });
  });
  await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
  const status = page.getByRole("status", { name: "模擬送信結果" });
  const refresh = page.getByRole("button", { name: "最新の送信結果を確認" });
  for (const state of ["別の送信処理が進行中", "模擬送信を実行中"]) {
    await expect(status).toContainText(state);
    await expect(status).not.toContainText("受理: 0件");
    await refresh.click();
  }
  await expect(status).toContainText("追加で送信する打刻はありません");
  expect([posts, gets]).toEqual([1, 2]);
  await page.route(
    "**/api/v1/admin/demo/attendance-batch",
    (route) => route.fulfill({ status: 500, json: { code: "storage_error" } }),
    { times: 1 },
  );
  await page.getByRole("button", { name: "模擬送信を1回実行" }).click();
  await expect(page.getByRole("alert")).toContainText(
    "送信結果を確認できません",
  );
  await expect(page.getByRole("alert")).not.toContainText(
    "もう一度お試しください",
  );
  await refresh.click();
  await expect(status).toContainText("追加で送信する打刻はありません");
  expect([posts, gets]).toEqual([1, 3]);
});

test("lost preparation and sync responses guide users to history or the roster without resubmission", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  await page.getByRole("button", { name: "新入社員として出社を記録" }).click();
  await expect(page.getByText("出社を記録しました")).toBeVisible();
  await page.getByRole("button", { name: "月別履歴を見る" }).click();
  await page.getByRole("button", { name: "社員選択に戻る" }).click();
  await page.getByRole("button", { name: "管理者として開く" }).click();
  await page.getByRole("button", { name: "組織同期・模擬送信" }).click();
  let posts = 0;
  for (const [path, label, reason] of [
    ["demo/past-check-in", "前日分の架空打刻を用意", "新入社員の月別履歴"],
    ["organization-sync", "架空の月初名簿を同期", "名簿との連携状況"],
  ]) {
    await page.route("**/api/v1/admin/" + path, async (route) => {
      if (route.request().method() !== "POST") return route.continue();
      posts++;
      const result = await route.fetch();
      expect(result.ok()).toBeTruthy();
      await route.abort("failed");
    });
    await page.getByRole("button", { name: label }).click();
    await expect(page.getByRole("alert")).toContainText(reason);
  }
  expect(posts).toBe(2);
});

for (const width of [1280, 360]) {
  test(
    "guided handoff preserves the employee and the original time at " +
      width +
      "px",
    async ({ page }) => {
      await page.setViewportSize({ width, height: width === 1280 ? 768 : 800 });
      const writes: string[] = [];
      page.on("request", (request) => {
        const path = new URL(request.url()).pathname;
        if (request.method() === "POST" && path.startsWith("/api/v1/"))
          writes.push(path);
      });
      await beginFreshWorkspace(page);
      const button = (name: string) =>
        page.getByRole("button", { name, exact: true });
      const fits = async () =>
        expect(
          await page.evaluate(
            () => document.documentElement.scrollWidth <= window.innerWidth,
          ),
        ).toBeTruthy();
      await fits();
      await button("新入社員として出社を記録").click();
      await expect(page.getByText("出社を記録しました")).toBeVisible();
      await expect(button("月別履歴を見る")).toBeInViewport({ ratio: 1 });
      await button("月別履歴を見る").click();
      const times = page
        .getByRole("list", { name: "月内の打刻" })
        .locator("time");
      await expect(times).toHaveCount(1);
      const original = await times.first().getAttribute("datetime");
      expect(original).toBeTruthy();
      await expect(button("管理者に切り替えて同期へ")).toBeInViewport({
        ratio: 1,
      });
      await button("管理者に切り替えて同期へ").click();
      await expect(page.locator(".identity strong")).toHaveText("管理者");
      await expect(
        page.getByRole("heading", { name: "組織同期・模擬送信" }),
      ).toBeVisible();
      await expect(
        page.getByText(/まだ模擬送信を実行していません/),
      ).toBeVisible();
      expect(writes).toEqual(["/api/v1/me/check-ins"]);
      await fits();
      const send = button("模擬送信を1回実行");
      const summary = page.getByRole("status", { name: "模擬送信結果" });
      await button("前日分の架空打刻を用意").click();
      await expect(
        page.getByText(/架空の前日打刻を追加しました/),
      ).toBeVisible();
      await send.click();
      await expect(summary).toContainText("社員コード未確定で保留: 2件");
      await expect(summary).toContainText("送信試行: 0件");
      await button("架空の月初名簿を同期").click();
      await expect(page.getByText(/1件、社員へ紐付けました/)).toBeVisible();
      await expect(summary).toContainText("名簿同期前の送信結果");
      await expect(summary).not.toContainText("連携を待っています");
      await send.click();
      await expect(summary).toContainText("受理: 2件");
      await send.click();
      await expect(summary).toContainText("追加で送信する打刻はありません");
      await expect(summary).toContainText("送信試行: 0件");
      await fits();
      await button("新入社員に切り替えて履歴を見る").click();
      await expect(page.locator(".identity strong")).toHaveText(
        "架空の新入社員",
      );
      await expect(
        page.getByRole("heading", { name: "月別履歴" }),
      ).toBeVisible();
      await expect(times.first()).toBeVisible();
      await expect(
        page.locator('time[datetime="' + original + '"]'),
      ).toHaveCount(1);
      await expect(page.getByText(/名簿と連携済みです/)).toBeVisible();
      await expect(button("組織同期・模擬送信")).toHaveCount(0);
      await expect(page.getByText(/ZAC連携待ちです/)).toHaveCount(0);
      await fits();
      expect(writes).toEqual([
        "/api/v1/me/check-ins",
        "/api/v1/admin/demo/past-check-in",
        "/api/v1/admin/demo/attendance-batch",
        "/api/v1/admin/organization-sync",
        "/api/v1/admin/demo/attendance-batch",
        "/api/v1/admin/demo/attendance-batch",
      ]);
    },
  );
}

test("new hire without a receipt is not prompted to sync an empty history", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "架空の新入社員");
  await page.getByRole("button", { name: "月別履歴", exact: true }).click();
  await expect(page.getByText("この月の打刻はありません。")).toBeVisible();
  await expect(
    page.getByRole("button", { name: "管理者に切り替えて同期へ" }),
  ).toHaveCount(0);
  await expect(
    page.getByText(/履歴を確認したら、管理者に切り替えて/),
  ).toHaveCount(0);
});
