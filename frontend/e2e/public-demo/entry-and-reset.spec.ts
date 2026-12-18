import { expect } from "@playwright/test";
import jsQR from "jsqr";
import {
  test,
  beginFreshWorkspace,
  chooseAccount,
  freshSession,
  resetWorkspace,
} from "./workspace";

test("a slow first visit explains the demo without issuing a QR or recording a punch", async ({
  page,
}, testInfo) => {
  let release!: () => void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  const writes: string[] = [];
  page.on("request", (request) => {
    if (request.method() === "POST")
      writes.push(new URL(request.url()).pathname);
  });
  await page.route("**/demo/session", async (route) => {
    await gate;
    await route.continue();
  });
  const session = freshSession(page);
  try {
    await page.goto("/demo/start", { waitUntil: "domcontentloaded" });
    await expect(page.getByRole("status")).toContainText(
      "このままお待ちください",
    );
    await expect(
      page.getByRole("heading", { name: /スマホで出社打刻/ }),
    ).toBeVisible();
    await expect(page.getByRole("button")).toHaveCount(0);
    for (const width of [1366, 360]) {
      await page.setViewportSize({ width, height: 768 });
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= window.innerWidth,
        ),
      ).toBe(true);
      await page.screenshot({
        path: testInfo.outputPath(`preparing-${width}.png`),
        animations: "disabled",
      });
    }
  } finally {
    release();
    await session;
  }
  await expect(
    page.getByRole("button", { name: "新入社員として打刻を試す" }),
  ).toBeVisible();
  await expect(page.getByText(/このままお待ちください/)).toHaveCount(0);
  expect(writes).toEqual([]);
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
    page.getByRole("heading", { name: "ほかの機能を試す" }),
  ).toBeVisible();
  await expect(page.getByText(/前回のデータで再開しました/)).toHaveCount(0);
});

test("fixed browser entry, empty state, QR, resume and reset", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await beginFreshWorkspace(page);
  await expect(
    page.getByRole("heading", { name: "ほかの機能を試す" }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "新入社員として打刻を試す" }),
  ).toBeVisible();
  const main = page.getByRole("main");
  await expect(main.getByRole("heading", { level: 1 })).toContainText(
    "スマホで出社打刻",
  );
  await expect(main).toContainText("勤怠管理システム「ZAC」");
  await expect(main).toContainText("社内イベントの出席");
  const illustration = main.locator(".arrival-art");
  await expect(illustration).toBeVisible();
  await expect
    .poll(() =>
      illustration.evaluate((image: HTMLImageElement) => image.naturalWidth),
    )
    .toBeGreaterThan(0);
  const artResponse = await page.request.get(
    (await illustration.getAttribute("src"))!,
  );
  expect(artResponse.status()).toBe(200);
  expect(artResponse.headers()["content-type"]).toMatch(/^image\/webp/);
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
  await page.getByRole("button", { name: "新入社員として打刻を試す" }).click();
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
    page.getByRole("button", { name: "新入社員として打刻を試す" }),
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
    page.getByRole("heading", { name: "ほかの機能を試す" }),
  ).toBeVisible();
  await expect(page.getByText(/もう一度選んでください/)).toBeVisible();
  await chooseAccount(page, "社員A");
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
});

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
      await page.getByRole("button", { name: "デモを初期状態に戻す" }).click();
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
          page.getByRole("heading", { name: "ほかの機能を試す" }),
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
