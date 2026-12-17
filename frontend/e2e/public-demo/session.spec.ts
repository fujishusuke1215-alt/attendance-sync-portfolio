import { expect, type Page } from "@playwright/test";
import { gate } from "../gate";
import {
  test,
  beginFreshWorkspace,
  chooseAccount,
  closeIsolatedBrowser,
  resetWorkspace,
} from "./workspace";

test("concurrent new hire profile and history reads stay in their browser workspace", async ({
  page,
  browser,
}) => {
  const second = await browser.newContext({
    baseURL: process.env.ATTENDANCE_TEST_ORIGIN,
  });
  try {
    const other = await second.newPage();
    await Promise.all([beginFreshWorkspace(page), beginFreshWorkspace(other)]);
    const [receipt] = await Promise.all([
      page.waitForResponse(
        (r) =>
          r.request().method() === "POST" &&
          new URL(r.url()).pathname === "/api/v1/me/check-ins",
      ),
      page.getByRole("button", { name: "新入社員として出社を記録" }).click(),
      chooseAccount(other, "架空の新入社員"),
    ]);
    expect(receipt.status()).toBe(201);
    const { date, checkedAt } = await receipt.json();
    await expect(page.getByText("出社を記録しました")).toBeVisible();
    await expect(other.getByText("未打刻", { exact: true })).toBeVisible();

    // Both browsers have the same fictional external ID but only one made a check-in.
    const verify = async (target: Page, hasReceipt: boolean) => {
      const get = async (path: string) => {
        const reply = await target.request.get("/api/v1/me" + path, {
          headers: { "X-Demo-Employee": "pending" },
        });
        expect(reply.status()).toBe(200);
        return reply.json();
      };
      const [profile, today, month] = await Promise.all([
        get(""),
        get("/check-ins/today"),
        get("/check-ins?month=" + date.slice(0, 7)),
      ]);
      expect(profile.zacStatus).toBe("pending");
      expect(today.checkedAt).toBe(
        hasReceipt && today.date === date ? checkedAt : null,
      );
      expect(month.items).toEqual(hasReceipt ? [{ date, checkedAt }] : []);
    };
    await Promise.all([verify(page, true), verify(other, false)]);
  } finally {
    await closeIsolatedBrowser(second);
  }
});

test("office QR in another tab clears the old administrator view", async ({
  page,
}, testInfo) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "管理者");
  await page.getByRole("button", { name: "出社打刻用QR" }).click();
  await page.getByRole("button", { name: "QRを初回発行" }).click();
  // Let the source tab finish reading the new employee before the other tab commits.
  const held = gate();
  await page.context().route("**/api/v1/me/check-ins", async (route) => {
    if (route.request().method() === "POST") await held.wait;
    await route.continue();
  });
  const popupPromise = page.context().waitForEvent("page");
  await page
    .getByRole("button", { name: "ブラウザーで架空の新入社員としてQRを開く" })
    .click();
  const popup = await popupPromise;
  try {
    await expect(page.locator(".identity strong")).toHaveText("架空の新入社員");
    await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
  } finally {
    held.release();
  }
  await expect(popup.getByText("出社を記録しました")).toBeVisible();
  const checkedAt = await popup
    .locator(".punch-card time")
    .getAttribute("datetime");
  expect(checkedAt).toBeTruthy();
  await popup.close();
  await expect(page.getByText("管理者", { exact: true })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "出社打刻用QR" })).toHaveCount(
    0,
  );
  const stale = await page.request.get("/api/v1/admin/attendance-qr", {
    headers: { "X-Demo-Employee": "admin" },
  });
  expect(stale.status()).toBe(401);
  await expect(page.getByText("打刻済み", { exact: true })).toBeVisible();
  await expect(page.locator(".today-card time")).toHaveAttribute(
    "datetime",
    checkedAt!,
  );
  await page.getByRole("button", { name: "月別履歴", exact: true }).click();
  await expect(page.getByText(/1日分の打刻/)).toBeVisible();
  await expect(page.locator(".records time")).toHaveAttribute(
    "datetime",
    checkedAt!,
  );
  await page.screenshot({
    path: testInfo.outputPath("review-returned-history.png"),
    fullPage: true,
  });
});

test("event QR and reset in another tab discard the previous identity", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "管理者");
  await page.getByRole("button", { name: "イベント作成・QR管理" }).click();
  await page
    .getByRole("button", { name: "品質保証ナレッジ会", exact: true })
    .click();
  await page
    .getByRole("button", {
      name: /開催回の詳細を表示 第1回 今日の品質レビュー会/,
    })
    .click();
  const popupPromise = page.context().waitForEvent("page");
  await page
    .getByRole("button", { name: "ブラウザーで社員Aとして受付する" })
    .click();
  const popup = await popupPromise;
  await expect(
    popup.getByText(/出席を記録しました|今日は出席受付済みです/),
  ).toBeVisible();
  await popup.close();
  await expect(page.locator(".identity strong")).toHaveText("社員A");
  await expect(
    page.getByRole("button", { name: "イベント作成・QR管理" }),
  ).toHaveCount(0);
  const other = await page.context().newPage();
  try {
    await other.goto("/demo/start");
    await expect(
      other.getByRole("button", { name: "前回の続きから開く" }),
    ).toBeVisible();
    await other.getByRole("button", { name: "前回の続きから開く" }).click();
    await resetWorkspace(other);
    await expect(
      page.getByRole("heading", { name: "出社ノートを試す" }),
    ).toBeVisible();
    await expect(page.locator(".identity strong")).toHaveCount(0);
    await chooseAccount(page, "架空の新入社員");
    await page.getByRole("button", { name: "月別履歴", exact: true }).click();
    await expect(page.getByText("この月の打刻はありません。")).toBeVisible();
  } finally {
    await other.close();
  }
});

test("seeded event QR is unique per workspace and rejects an old workspace token", async ({
  page,
  browser,
}) => {
  const origin = new URL(process.env.ATTENDANCE_TEST_ORIGIN!).origin;
  const select = async (target: Page, employee: string) => {
    const response = await target.request.post("/demo/session", {
      headers: { Origin: origin },
      data: { employee },
    });
    expect(response.status()).toBe(200);
  };
  const token = async (target: Page) => {
    const response = await target.request.get(
      "/api/v1/admin/event-occurrences/40000000-0000-4000-8000-000000000002/qr",
      {
        headers: { "X-Demo-Employee": "admin" },
      },
    );
    expect(response.status()).toBe(200);
    return (await response.json()).current.token as string;
  };
  await beginFreshWorkspace(page);
  await chooseAccount(page, "管理者");
  const first = await token(page);
  expect(first === (await token(page))).toBeTruthy();
  const auditPath =
    "/api/v1/admin/event-occurrences/40000000-0000-4000-8000-000000000002/qr/audit";
  const audit = await page.request.get(auditPath, {
    headers: { "X-Demo-Employee": "admin" },
  });
  expect(audit.status()).toBe(200);
  expect((await audit.json()).entries.length).toBe(2);
  const isolated = await browser.newContext({ baseURL: origin });
  try {
    const second = await isolated.newPage();
    await second.goto("/demo/start");
    await expect(
      second.getByRole("heading", { name: "出社ノートを試す" }),
    ).toBeVisible();
    await select(second, "admin");
    const secondToken = await token(second);
    expect(first !== secondToken).toBeTruthy();
    await select(second, "a");
    const submit = (qrToken: string) =>
      second.request.post("/api/v1/me/event-attendances", {
        headers: { Origin: origin, "X-Demo-Employee": "a" },
        data: { occurrenceId: "40000000-0000-4000-8000-000000000002", qrToken },
      });
    expect((await submit(first)).status()).toBe(410);
    expect((await submit(secondToken)).ok()).toBeTruthy();
    await select(page, "admin");
    await resetWorkspace(page);
    await expect(
      page.getByRole("heading", { name: "出社ノートを試す" }),
    ).toBeVisible();
    await select(page, "admin");
    expect(first !== (await token(page))).toBeTruthy();
    await select(page, "a");
    const oldAfterReset = await page.request.post(
      "/api/v1/me/event-attendances",
      {
        headers: { Origin: origin, "X-Demo-Employee": "a" },
        data: {
          occurrenceId: "40000000-0000-4000-8000-000000000002",
          qrToken: first,
        },
      },
    );
    expect(oldAfterReset.status()).toBe(410);
  } finally {
    await closeIsolatedBrowser(isolated);
  }
});

test("QR login keeps the requested employee across the selection and session requests", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  let posts = 0;
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      new URL(request.url()).pathname === "/api/v1/me/check-ins"
    )
      posts++;
  });
  let switched = false;
  await page.route("**/demo/session", async (route) => {
    const response = await route.fetch();
    if (route.request().method() === "POST" && !switched) {
      switched = true;
      const change = await page.request.post("/demo/session", {
        headers: { Origin: new URL(page.url()).origin },
        data: { employee: "b" },
      });
      expect(change.ok()).toBeTruthy();
    }
    await route.fulfill({ response });
  });
  await page.getByRole("button", { name: "新入社員として出社を記録" }).click();
  await expect(page.locator(".identity strong")).toHaveText("社員B");
  await expect(page.getByText("疑似ログインを確認できません")).toBeVisible();
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
  expect(posts).toBe(0);
  await page.reload();
  await page.getByRole("button", { name: "前回の続きから開く" }).click();
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
  expect(posts).toBe(0);
});

test("a delayed quick start cannot navigate over another tab's account selection", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  const prepared = gate();
  const release = gate();
  let posts = 0;
  page.on("request", (r) => {
    if (
      r.method() === "POST" &&
      new URL(r.url()).pathname === "/api/v1/me/check-ins"
    )
      posts++;
  });
  await page.route("**/demo/experience/office-check-in", async (route) => {
    const response = await route.fetch();
    prepared.release();
    await release.wait;
    await route.fulfill({ response });
  });
  const other = await page.context().newPage();
  try {
    await other.goto("/demo/start");
    await other.getByRole("button", { name: "前回の続きから開く" }).click();
    await page
      .getByRole("button", { name: "新入社員として出社を記録" })
      .click();
    await prepared.wait;
    await page.locator(".demo-session-actions summary").click();
    await expect(
      page.getByRole("button", { name: "体験を終了して初期状態に戻す" }),
    ).toBeDisabled();
    await chooseAccount(other, "社員B");
    await expect(page.locator(".identity strong")).toHaveText("社員B");
    release.release();
    await page.getByRole("button", { name: "月別履歴", exact: true }).click();
    await expect(page.getByText("この月の打刻はありません。")).toBeVisible();
    await expect(page.locator(".identity strong")).toHaveText("社員B");
    expect(posts).toBe(0);
  } finally {
    release.release();
    await other.close();
  }
});

test("the shortcut waits for granted access and does not request admin data after self-revocation", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  const button = (name: string) =>
    page.getByRole("button", { name, exact: true });
  await button("管理者として開く").click();
  const target = page.getByLabel("対象の社員");
  const self = target.locator("option").filter({ hasText: /（自分）$/ });
  await expect(self).toHaveCount(1);
  await target.selectOption({ label: await self.innerText() });
  await button("管理者権限を解除").click();
  await button("変更を確定").click();
  await expect(
    page.getByText("自分の管理者権限を解除しました。"),
  ).toBeVisible();
  await button("社員を切り替える").click();
  await button("新入社員として出社を記録").click();
  await button("月別履歴を見る").click();
  const profile = gate();
  let adminReads = 0;
  page.on("request", (r) => {
    if (new URL(r.url()).pathname.startsWith("/api/v1/admin/")) adminReads++;
  });
  await page.route("**/api/v1/me", async (route) => {
    await profile.wait;
    await route.continue();
  });
  try {
    await button("管理者に切り替えて同期へ").click();
    await expect(
      page.getByText("利用できる機能を確認しています。"),
    ).toBeVisible();
    await expect(button("模擬送信を1回実行")).toHaveCount(0);
  } finally {
    profile.release();
  }
  await expect(page.getByRole("alert")).toContainText("管理者権限がありません");
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
  expect(adminReads).toBe(0);
});

test("a lost direct account selection reply rechecks the session without replaying a punch", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  const button = (name: string) =>
    page.getByRole("button", { name, exact: true });
  let writes = 0;
  page.on("request", (r) => {
    if (
      r.method() === "POST" &&
      new URL(r.url()).pathname.startsWith("/api/v1/")
    )
      writes++;
  });
  await button("新入社員として出社を記録").click();
  await button("月別履歴を見る").click();
  await expect(page.getByRole("list", { name: "月内の打刻" })).toBeVisible();
  let selections = 0;
  await page.route("**/demo/session", async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    selections++;
    const result = await route.fetch();
    expect(result.ok()).toBeTruthy();
    expect((await result.json()).employee).toBe("admin");
    await route.abort("failed");
  });
  await button("管理者に切り替えて同期へ").click();
  await expect(page.locator(".identity strong")).toHaveText("管理者");
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
  await expect(button("組織同期・模擬送信")).toBeVisible();
  await expect(page.getByText("出社を記録しました")).toHaveCount(0);
  await expect(page.getByRole("list", { name: "月内の打刻" })).toHaveCount(0);
  expect([selections, writes]).toEqual([1, 1]);
});
