import { gate } from "./gate";
import { expect, test, type Page } from "@playwright/test";
import jsQR from "jsqr";

test.use({ viewport: { width: 1440, height: 1000 } });

async function chooseAccount(page: Page, name: string) {
  const accounts = page.locator("details.demo-account-list");
  if (
    !(await accounts.evaluate(
      (element) => (element as HTMLDetailsElement).open,
    ))
  )
    await accounts.locator("summary").click();
  await accounts.getByRole("button", { name, exact: true }).click();
  await expect(page.locator(".identity strong")).toHaveText(name);
}

async function freshSession(page: Page) {
  // Wait for the Flyway-backed cold start separately from the UI assertions.
  const response = await page.waitForResponse(
    (r) =>
      r.request().method() === "GET" &&
      new URL(r.url()).pathname === "/demo/session",
  );
  expect(response.status()).toBe(200);
  const session = await response.json();
  expect(session).toMatchObject({
    employee: null,
    publicDemo: true,
    resumeAvailable: false,
    currentSampleData: true,
  });
  expect(session.initializedMillis).toBeGreaterThan(0);
  console.log(
    "Fresh workspace initialized in " + session.initializedMillis + " ms",
  );
}

async function resetWorkspace(page: Page) {
  const fresh = freshSession(page);
  await page.locator(".demo-session-actions summary").click();
  page.once("dialog", (dialog) => void dialog.accept());
  const reset = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname === "/demo/reset" &&
      response.request().method() === "POST",
  );
  await page
    .getByRole("button", { name: "体験を終了して初期状態に戻す" })
    .click();
  expect((await reset).ok()).toBeTruthy();
  await fresh;
  await expect(page.locator(".demo-session-actions")).not.toHaveAttribute(
    "open",
    "",
  );
  await expect(
    page.getByRole("heading", { name: "出社ノートを試す" }),
  ).toBeVisible();
}

async function beginFreshWorkspace(page: Page) {
  await Promise.all([freshSession(page), page.goto("/demo/start")]);
  // Playwright supplies a new context. A resume prompt here would indicate a leaked workspace.
  await expect(
    page.getByRole("heading", { name: "出社ノートを試す" }),
  ).toBeVisible();
}

async function switchAccount(page: Page, name: string) {
  const switchButton = page.getByRole("button", { name: "社員を切り替える" });
  await expect(switchButton).toBeVisible();
  await switchButton.click();
  await chooseAccount(page, name);
}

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

test("a reset discards the old identity even if opening the replacement fails", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  await chooseAccount(page, "管理者");
  let failNextSession = false;
  await page.route("**/demo/reset", async (route) => {
    const response = await route.fetch();
    failNextSession = response.ok();
    await route.fulfill({ response });
  });
  await page.route("**/demo/session", async (route) => {
    if (failNextSession && route.request().method() === "GET") {
      failNextSession = false;
      await route.abort("failed");
    } else {
      await route.continue();
    }
  });
  await resetWorkspace(page);
  await expect(page.locator(".identity strong")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "権限管理" })).toHaveCount(0);
  await chooseAccount(page, "架空の新入社員");
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
});

test("older workspace data offers resume or an explicit reset", async ({
  page,
}) => {
  let oldSample = true;
  await page.route("**/demo/session", async (route) => {
    if (!oldSample || route.request().method() !== "GET") {
      await route.continue();
      return;
    }
    oldSample = false;
    const response = await route.fetch();
    const session = await response.json();
    await route.fulfill({
      response,
      json: { ...session, currentSampleData: false, resumeAvailable: true },
    });
  });
  await page.goto("/demo/start");
  await expect(page.getByText(/デモ内容が更新されています/)).toBeVisible();
  await expect(
    page.getByRole("button", { name: "前回の続きから開く" }),
  ).toBeVisible();
  page.once("dialog", (dialog) => void dialog.accept());
  await Promise.all([
    freshSession(page),
    page.getByRole("button", { name: "初期状態から始める" }).click(),
  ]);
  await expect(
    page.getByRole("heading", { name: "出社ノートを試す" }),
  ).toBeVisible();
  await expect(page.getByText(/以前のデモ領域を続けています/)).toHaveCount(0);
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
    await isolated.close();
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

test("fixed browser entry, empty state, QR, resume and reset", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await beginFreshWorkspace(page);
  await expect(
    page.getByRole("heading", { name: "出社ノートを試す" }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "新入社員として出社を記録" }),
  ).toBeVisible();
  const script = await page
    .locator('script[type="module"][src]')
    .first()
    .getAttribute("src");
  const icon = await page.locator('link[rel="icon"]').getAttribute("href");
  expect(icon).toMatch(/^\/assets\/mark-[\w-]+\.svg$/);
  const iconResponse = await page.request.get(icon!);
  expect(iconResponse.ok()).toBeTruthy();
  expect(iconResponse.headers()["content-type"]).toMatch(/^image\/svg\+xml/);
  const stylesheet = await page
    .locator('link[rel="stylesheet"]')
    .first()
    .getAttribute("href");
  expect(script).toBeTruthy();
  expect(stylesheet).toBeTruthy();
  const scriptResponse = await page.request.get(script!);
  const styleResponse = await page.request.get(stylesheet!);
  expect(scriptResponse.status()).toBe(200);
  expect(scriptResponse.headers()["content-type"]).toMatch(
    /(?:text|application)\/(?:javascript|x-javascript)/i,
  );
  expect(styleResponse.status()).toBe(200);
  expect(styleResponse.headers()["content-type"]).toMatch(/text\/css/i);
  await expect
    .poll(() =>
      page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    )
    .toBe(true);

  await page.keyboard.press("Tab");
  await expect(
    page.getByRole("link", { name: "本文へスキップ" }),
  ).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("main")).toBeFocused();
  await expect(page).toHaveURL(/\/demo\/start$/);
  await page.screenshot({
    path: "test-results/public-demo-entry-390.png",
    fullPage: true,
  });

  const qrPixels = await page.evaluate(async () => {
    const image = new Image();
    image.src = "/demo-start.png";
    await image.decode();
    const canvas = document.createElement("canvas");
    canvas.width = image.naturalWidth;
    canvas.height = image.naturalHeight;
    const context = canvas.getContext("2d");
    if (!context) throw new Error("Canvas is unavailable.");
    context.drawImage(image, 0, 0);
    return {
      data: Array.from(
        context.getImageData(0, 0, canvas.width, canvas.height).data,
      ),
      width: canvas.width,
      height: canvas.height,
    };
  });
  const decodedStartUrl = jsQR(
    new Uint8ClampedArray(qrPixels.data),
    qrPixels.width,
    qrPixels.height,
  )?.data;
  expect(decodedStartUrl).toBe(
    "https://attendance-sync-portfolio-demo.onrender.com/demo/start",
  );

  await page.locator("details.demo-account-list summary").click();
  await page
    .getByRole("button", { name: "架空の新入社員", exact: true })
    .click();
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "月別履歴", exact: true }).click();
  await expect(page.getByText("この月の打刻はありません。")).toBeVisible();

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "新入社員として出社を記録" }).click();
  await expect(page.getByText("出社を記録しました")).toBeVisible();
  const firstTime = await page.locator(".today-card time").innerText();
  await page.getByRole("button", { name: "月別履歴", exact: true }).click();
  await expect(page.getByText(/1日分の打刻/)).toBeVisible();

  await page.reload();
  await expect(
    page.getByRole("heading", { name: "前回の続きから試しますか？" }),
  ).toBeVisible();
  await page.getByRole("button", { name: "前回の続きから開く" }).click();
  await expect(page.getByText("打刻済み", { exact: true })).toBeVisible();
  await expect(page.locator(".today-card time")).toHaveText(firstTime);

  await resetWorkspace(page);
  await expect(
    page.getByRole("button", { name: "新入社員として出社を記録" }),
  ).toBeVisible();
  await expect(
    page.getByRole("heading", { name: "前回の続きから試しますか？" }),
  ).toHaveCount(0);
  await page.locator("details.demo-account-list summary").click();
  await page
    .getByRole("button", { name: "架空の新入社員", exact: true })
    .click();
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
});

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
    await isolatedContext.close();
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

test("unsupported session actor is safely returned to the selector", async ({
  page,
}) => {
  await beginFreshWorkspace(page);
  const selected = await page.request.post("/demo/session", {
    headers: { Origin: new URL(page.url()).origin },
    data: { employee: "observer" },
  });
  expect(selected.status()).toBe(200);
  await page.reload();
  await expect(
    page.getByRole("heading", { name: "出社ノートを試す" }),
  ).toBeVisible();
  await expect(page.getByText(/もう一度選んでください/)).toBeVisible();
  await chooseAccount(page, "社員A");
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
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

for (const scenario of [
  "committed",
  "not delivered",
  "gateway timeout",
  "reset and lookup lost",
]) {
  test(
    "reset rechecks the session without repeating the deletion: " + scenario,
    async ({ page }) => {
      const committed =
        scenario === "committed" || scenario === "gateway timeout";
      await beginFreshWorkspace(page);
      await chooseAccount(page, "管理者");
      let resets = 0;
      await page.route("**/demo/reset", async (route) => {
        resets++;
        if (committed) {
          const reply = await route.fetch();
          expect(reply.status()).toBe(204);
        }
        if (scenario === "gateway timeout")
          return route.fulfill({ status: 504, body: "" });
        await route.abort("failed");
      });
      if (scenario === "reset and lookup lost") {
        await page.route("**/demo/session", (route) => route.abort("failed"), {
          times: 1,
        });
      }
      await page.locator(".demo-session-actions summary").click();
      page.once("dialog", (dialog) => void dialog.accept());
      const check = page.waitForRequest(
        (r) => r.method() === "GET" && r.url().endsWith("/demo/session"),
        { timeout: 13000 },
      );
      await page
        .getByRole("button", { name: "体験を終了して初期状態に戻す" })
        .click();
      const request = await check;
      if (scenario === "reset and lookup lost") {
        const alert = page.getByRole("alert");
        await expect(alert).toContainText("初期化後の状態を確認できません");
        await expect(page.locator(".identity strong")).toHaveCount(0);
        await alert.getByRole("button", { name: "もう一度試す" }).click();
        await expect(
          page.getByRole("button", { name: "前回の続きから開く" }),
        ).toBeVisible();
        await expect(page.locator(".identity strong")).toHaveCount(0);
        expect(resets).toBe(1);
        return;
      }
      expect((await request.response())?.ok()).toBe(true);
      await expect(page.locator(".identity strong")).toHaveCount(0);
      await expect(page.getByRole("button", { name: "権限管理" })).toHaveCount(
        0,
      );
      if (committed) {
        await expect(
          page.getByRole("heading", { name: "出社ノートを試す" }),
        ).toBeVisible();
        await chooseAccount(page, "架空の新入社員");
        await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
      } else {
        await expect(page.getByRole("alert")).toContainText(
          "初期化の結果を確認できません",
        );
        await page.getByRole("button", { name: "前回の続きから開く" }).click();
        await expect(page.locator(".identity strong")).toHaveText("管理者");
        await expect(page.getByRole("alert")).toHaveCount(0);
      }
      expect(resets).toBe(1);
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
