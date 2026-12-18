import { readFile } from "node:fs/promises";
import jsQR from "jsqr";
import type { Locator, Page } from "@playwright/test";
import { createPrintableQr } from "../src/admin/qrprint/qrPresentation.mjs";
import { tokyoDate } from "../src/calendar";
import {
  attendanceQr,
  expect,
  limitedAccess,
  limitedOrigin,
  normalLink,
  origin,
  test,
} from "./support";

const headers = { Origin: origin, "X-Demo-Employee": "admin" };
const printButton = "印刷用PNGをダウンロード";

function button(page: Page | Locator, name: string) {
  return page.getByRole("button", { name, exact: true });
}

async function signIn(page: Page, label = "管理者", url = normalLink) {
  await page.goto(url);
  await button(page, label).click();
  await expect(page.locator(".identity strong")).toHaveText(label);
}

async function current(page: Page, path: string) {
  const response = await page.request.get(path, { headers });
  expect(response.status()).toBe(200);
  return (await response.json()).current as { url: string; revision: string };
}

async function registerBackground(
  page: Page,
  editor: Locator,
  mimeType = "image/png",
) {
  const payload = await page.evaluate((mime) => {
    const canvas = document.createElement("canvas");
    canvas.width = 120;
    canvas.height = 80;
    const ctx = canvas.getContext("2d")!;
    ctx.fillStyle = "#203451";
    ctx.fillRect(0, 0, 120, 80);
    ctx.fillStyle = "#b44368";
    ctx.fillRect(65, 0, 55, 80);
    return canvas.toDataURL(mime).split(",")[1];
  }, mimeType);
  await editor.getByLabel("登録する画像の名前").fill("架空の背景");
  await editor.getByLabel("画像ファイル").setInputFiles({
    name: mimeType === "image/png" ? "sample.png" : "sample.jpg",
    mimeType,
    buffer: Buffer.from(payload, "base64"),
  });
  await button(editor, "背景を登録").click();
  await expect(
    editor.getByRole("status").filter({ hasText: "背景を登録しました" }),
  ).toBeVisible();
  const select = editor.getByLabel("使用する背景");
  await expect(select).toHaveValue("");
  await select.selectOption({ label: "架空の背景（120 × 80 px）" });
  return select.inputValue();
}

async function verifyPng(
  page: Page,
  editor: Locator,
  expectedUrl: string,
  expectedFilename: string,
  width: number,
  height: number,
) {
  const pending = page.waitForEvent("download");
  await button(editor, printButton).click();
  const file = await pending;
  expect(file.suggestedFilename()).toBe(expectedFilename);
  const bytes = await readFile(await file.path());
  expect(bytes.readUInt32BE(16)).toBe(width);
  expect(bytes.readUInt32BE(20)).toBe(height);
  const actual = bytes.toString("base64");
  const pixels = await editor
    .getByRole("img", { name: "印刷プレビュー" })
    .evaluate(async (preview: HTMLCanvasElement, data) => {
      const img = new Image();
      img.src = "data:image/png;base64," + data;
      await img.decode();
      const output = document.createElement("canvas");
      output.width = img.width;
      output.height = img.height;
      const ctx = output.getContext("2d", { alpha: false })!;
      ctx.drawImage(img, 0, 0);
      const exported = ctx.getImageData(0, 0, img.width, img.height).data;
      const visible = preview
        .getContext("2d")!
        .getImageData(0, 0, img.width, img.height).data;
      const samePixels = exported.every(
        (value, index) => value === visible[index],
      );
      const scale = Math.min(1, 850 / Math.max(img.width, img.height));
      output.width = Math.round(img.width * scale);
      output.height = Math.round(img.height * scale);
      ctx.drawImage(img, 0, 0, output.width, output.height);
      const rgba = ctx.getImageData(0, 0, output.width, output.height).data;
      const chunks: string[] = [];
      for (let offset = 0; offset < rgba.length; offset += 16384) {
        chunks.push(
          String.fromCharCode(...rgba.subarray(offset, offset + 16384)),
        );
      }
      return {
        samePixels,
        width: output.width,
        height: output.height,
        data: btoa(chunks.join("")),
      };
    }, actual);
  expect(pixels.samePixels).toBe(true);
  const decoded = jsQR(
    new Uint8ClampedArray(Buffer.from(pixels.data, "base64")),
    pixels.width,
    pixels.height,
  );
  // Avoid printing QR credentials in assertion output.
  expect(decoded?.data === expectedUrl).toBe(true);
  const url = new URL(decoded!.data);
  const hash = new URLSearchParams(url.hash.slice(1));
  expect([...url.searchParams.keys()]).toEqual([]);
  expect([...hash.keys()]).toEqual(
    url.pathname === "/qr-event" ? ["qr", "occurrence"] : ["qr"],
  );
}

test("the office poster reloads its saved layout and rejects a rotation during PNG creation", async ({
  page,
}) => {
  await signIn(page);
  await button(page, "出社打刻用QR").click();
  await button(page, "QRを初回発行").click();
  await expect(page.getByAltText("掲示用の出社打刻QR")).toBeVisible();
  await button(page, "印刷デザインを開く").click();
  const editor = page.getByRole("region", {
    name: "印刷デザイン",
    exact: true,
  });
  await editor.getByLabel("用紙").selectOption("custom");
  await editor.getByLabel("幅（px）").fill("1000");
  await editor.getByLabel("高さ（px）").fill("1300");
  await editor.getByLabel("見出し").fill("今日の出社を記録");
  await editor
    .getByLabel("案内文")
    .fill(
      "標準カメラで読み取ってください。\n画面の案内に従って進んでください。",
    );
  await editor.getByLabel("左からの位置（%）").fill("100");
  await expect(button(editor, "印刷設定を保存")).toBeDisabled();
  await expect(editor.getByRole("alert")).toContainText("はみ出さず");
  await editor.getByLabel("左からの位置（%）").fill("29");
  await editor.getByLabel("上からの位置（%）").fill("34");
  await editor.getByLabel("QRの大きさ（短辺の%）").fill("42");
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByText("印刷設定を保存しました。")).toBeVisible();
  const before = await editor
    .getByRole("img", { name: "印刷プレビュー" })
    .evaluate((canvas: HTMLCanvasElement) => canvas.toDataURL());
  await button(page, "印刷デザインを閉じる").click();
  await button(page, "印刷デザインを開く").click();
  await expect(editor.getByLabel("見出し")).toHaveValue("今日の出社を記録");
  await expect(editor.getByLabel("左からの位置（%）")).toHaveValue("29");
  await expect
    .poll(async () => {
      const after = await editor
        .getByRole("img", { name: "印刷プレビュー" })
        .evaluate((canvas: HTMLCanvasElement) => canvas.toDataURL());
      return after === before;
    })
    .toBe(true);

  const background = await registerBackground(page, editor);
  await editor.getByLabel("背景の拡大率（%）").fill("150");
  await editor.getByLabel("背景の横位置（%）").fill("25");
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByText("印刷設定を保存しました。")).toBeVisible();
  await button(page, "印刷デザインを閉じる").click();
  await button(page, "印刷デザインを開く").click();
  await expect(editor.getByLabel("使用する背景")).toHaveValue(background);
  await expect(editor.getByLabel("背景の拡大率（%）")).toHaveValue("150");
  await expect(editor.getByLabel("背景の横位置（%）")).toHaveValue("25");
  const picture = editor.getByRole("img", { name: "印刷プレビュー" });
  const edge = () =>
    picture.evaluate(
      (canvas: HTMLCanvasElement) =>
        canvas
          .getContext("2d")!
          .getImageData(0, Math.floor(canvas.height / 2), 1, 1).data[0],
    );
  await expect.poll(edge).toBeLessThan(200);
  await editor.getByText("登録済みの背景画像を管理").click();
  await button(editor, "「架空の背景」を削除").click();
  await expect(
    editor.getByRole("group", { name: "背景画像の削除確認" }),
  ).toContainText("架空の背景");
  await expect(
    editor.getByRole("img", { name: "削除対象: 架空の背景" }),
  ).toBeVisible();
  await button(editor, "キャンセル").click();
  await expect(editor.getByLabel("使用する背景")).toHaveValue(background);
  await button(editor, "「架空の背景」を削除").click();
  await button(editor, "削除を確定").click();
  await expect(editor.getByRole("alert")).toContainText(
    "使用中のため削除できません",
  );
  await expect(editor.getByRole("alert")).toContainText("出社用");
  await expect(editor.getByLabel("使用する背景")).toHaveValue(background);

  expect(
    (
      await page.request.post(attendanceQr + "/rotate", {
        headers,
        data: { expectedRevision: "1" },
      })
    ).status(),
  ).toBe(200);
  let downloads = 0;
  page.on("download", () => downloads++);
  await button(page, "QR画像をダウンロード").click();
  await expect(
    page.getByRole("alert").filter({ hasText: "QRの発行状態が変わりました" }),
  ).toBeVisible();
  expect(downloads).toBe(0);

  let reads = 0;
  const routePattern = "**" + attendanceQr;
  await page.route(routePattern, async (route) => {
    if (++reads === 2) {
      expect(
        (
          await page.request.post(attendanceQr + "/rotate", {
            headers,
            data: { expectedRevision: "2" },
          })
        ).status(),
      ).toBe(200);
    }
    await route.continue();
  });
  await button(editor, printButton).click();
  await expect(
    editor.getByRole("alert").filter({ hasText: "QRの発行状態が変わりました" }),
  ).toBeVisible();
  expect(downloads).toBe(0);
  await page.unroute(routePattern);
  const latest = await current(page, attendanceQr);
  expect(latest.revision).toBe("3");
  await verifyPng(
    page,
    editor,
    latest.url,
    "attendance-qr-print-3.png",
    1000,
    1300,
  );
  expect((await current(page, attendanceQr)).revision).toBe("3");
  await editor.getByLabel("使用する背景").selectOption("");
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByText("印刷設定を保存しました。")).toBeVisible();
  await button(page, "印刷デザインを閉じる").click();
  await button(page, "印刷デザインを開く").click();
  await expect(editor.getByLabel("使用する背景")).toHaveValue("");
  await expect(editor.locator("option", { hasText: "架空の背景" })).toHaveCount(
    1,
  );
  await expect.poll(edge).toBe(255);
  await editor.getByText("登録済みの背景画像を管理").click();
  await button(editor, "「架空の背景」を削除").click();
  await button(editor, "削除を確定").click();
  await expect(
    editor.getByRole("status").filter({ hasText: "背景画像を削除しました" }),
  ).toBeVisible();
  await expect(editor.locator("option", { hasText: "架空の背景" })).toHaveCount(
    0,
  );
  await expect(editor.getByLabel("使用する背景")).toHaveValue("");
  await verifyPng(
    page,
    editor,
    latest.url,
    "attendance-qr-print-3.png",
    1000,
    1300,
  );

  const stale = await registerBackground(page, editor);
  await expect.poll(edge).toBeLessThan(200);
  expect(
    (
      await page.request.delete("/api/v1/admin/qr-print-backgrounds/" + stale, {
        headers,
      })
    ).status(),
  ).toBe(204);
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByRole("alert")).toContainText("選び直してください");
  await button(editor, "背景一覧を更新").click();
  await expect(editor.locator("option", { hasText: "架空の背景" })).toHaveCount(
    0,
  );
  await expect(editor.getByLabel("使用する背景")).toHaveValue(stale);
  await editor.getByLabel("使用する背景").selectOption("");
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByText("印刷設定を保存しました。")).toBeVisible();
});

test("the event poster identifies the occurrence and the saved paper PNG decodes as its event URL", async ({
  page,
}) => {
  await signIn(page);
  const created = await page.request.post("/api/v1/admin/events", {
    headers,
    data: { name: "架空の講座", startDate: tokyoDate() },
  });
  expect(created.status()).toBe(201);
  const {
    occurrences: [{ id }],
  } = (await created.json()) as { occurrences: [{ id: string }] };
  const path = "/api/v1/admin/event-occurrences/" + id + "/qr";
  await button(page, "イベント作成・QR管理").click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", { name: "架空の講座", exact: true })
    .click();
  await page
    .getByRole("list", { name: "架空の講座の開催回" })
    .getByRole("button", { name: "QRを表示・管理", exact: true })
    .click();
  await button(page, "印刷デザインを開く").click();
  const editor = page.getByRole("region", {
    name: "印刷デザイン",
    exact: true,
  });
  await expect(editor).toContainText("架空の講座 ／ 架空の講座");
  await expect(button(editor, printButton)).toBeDisabled();
  await editor.getByLabel("用紙").selectOption("B5 横");
  await editor.getByLabel("見出し").fill("講座の受付");
  const background = await registerBackground(page, editor, "image/jpeg");
  await editor
    .getByLabel("案内文")
    .fill("スマートフォンのカメラで読み取ってください。");
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByText("印刷設定を保存しました。")).toBeVisible();
  await button(page, "印刷デザインを閉じる").click();
  await button(page, "印刷デザインを開く").click();
  await expect(editor.getByLabel("用紙")).toHaveValue("B5 横");
  const guidance = editor.getByLabel("案内文");
  await guidance.fill("発行前に編集中の案内文");
  await button(page, "イベントQRを初回発行").click();
  await expect(page.getByAltText("架空の講座の掲示用イベントQR")).toBeVisible();
  await expect(button(page, "このPCで社員Aとして受付する")).toBeVisible();
  await expect(button(page, "社員Aとして出席する")).toHaveCount(0);
  const eventQr = page.getByRole("region", { name: "この回の出席用QRコード" });
  await expect(eventQr).toContainText("先にPCの接続用QR");
  await expect(eventQr).not.toContainText("デモでは別の端末");
  await expect(
    editor.getByText("プレビュー中のQRコード　発行番号 1"),
  ).toBeVisible();
  await expect(editor.getByLabel("見出し")).toHaveValue("講座の受付");
  await expect(editor.getByLabel("使用する背景")).toHaveValue(background);
  await expect.soft(guidance).toHaveValue("発行前に編集中の案内文");
  await guidance.fill("状態確認後も保持する変更");
  await button(page, "発行状態を確認").click();
  await expect(page.getByAltText("架空の講座の掲示用イベントQR")).toBeVisible();
  await expect(guidance).toHaveValue("状態確認後も保持する変更");
  await page.route("**" + path, (route) => route.abort("failed"), { times: 1 });
  await button(page, "発行状態を確認").click();
  const failed = eventQr
    .getByRole("alert")
    .filter({ hasText: "接続を確認できません" });
  await expect(failed).toBeVisible();
  await expect(guidance).toHaveValue("状態確認後も保持する変更");
  await expect(button(editor, "印刷設定を保存")).toBeDisabled();
  await expect(button(editor, printButton)).toBeDisabled();
  await button(failed, "もう一度試す").click();
  await expect(button(editor, printButton)).toBeEnabled();
  await expect(guidance).toHaveValue("状態確認後も保持する変更");
  const qr = await current(page, path);
  const url = new URL(qr.url);
  expect(url.pathname).toBe("/qr-event");
  expect(new URLSearchParams(url.hash.slice(1)).get("occurrence")).toBe(id);
  await verifyPng(
    page,
    editor,
    qr.url,
    `event-${id}-qr-print-1.png`,
    3035,
    2150,
  );
  expect((await current(page, path)).revision).toBe("1");
  await button(page, "イベントQRを更新").click();
  await button(page, "更新を確定").click();
  await expect(
    editor.getByText("プレビュー中のQRコード　発行番号 2"),
  ).toBeVisible();
  await expect(guidance).toHaveValue("状態確認後も保持する変更");
  await expect(editor.getByLabel("使用する背景")).toHaveValue(background);

  // Simulate a LAN-enabled gateway. The poster points at the phone origin,
  // while the PC shortcut must keep the current authenticated browser session.
  let phonePoster = "";
  await page.route(
    "**" + path,
    async (route) => {
      const response = await route.fetch();
      const data = await response.json();
      const { url, revision, issuedAt } = data.current;
      const token = new URLSearchParams(new URL(url).hash.slice(1)).get("qr");
      if (!token) throw new Error("The event QR has no token.");
      const poster = await createPrintableQr(
        limitedOrigin,
        { token, revision, issuedAt },
        id,
      );
      phonePoster = poster.image;
      await route.fulfill({ response, json: { ...data, current: poster } });
    },
    { times: 1 },
  );
  await button(page, "発行状態を確認").click();
  const poster = page.getByAltText("架空の講座の掲示用イベントQR");
  await expect
    .poll(
      async () =>
        !!phonePoster && (await poster.getAttribute("src")) === phonePoster,
    )
    .toBe(true);
  const opened = page.context().waitForEvent("page");
  await button(page, "このPCで社員Aとして受付する").click();
  const popup = await opened;
  try {
    const receipt = popup.getByRole("region", { name: "イベント出席受付" });
    await expect(receipt).toContainText("イベントの出席を記録しました");
    await expect(receipt).toContainText("架空の講座 ／ 架空の講座");
    await expect(popup.locator(".identity strong")).toHaveText("社員A");
    expect(new URL(popup.url()).origin === origin).toBe(true);
    await expect(popup.getByText("未打刻", { exact: true })).toBeVisible();
  } finally {
    await popup.close();
  }
});

async function openBoundaryEditor(page: Page, issue: boolean) {
  await signIn(page);
  const created = await page.request.post("/api/v1/admin/events", {
    headers,
    data: { name: "終了境界の架空イベント", startDate: tokyoDate() },
  });
  expect(created.status()).toBe(201);
  const {
    occurrences: [{ id }],
  } = (await created.json()) as { occurrences: [{ id: string }] };
  await button(page, "イベント作成・QR管理").click();
  await page
    .getByRole("region", { name: "イベントシリーズ" })
    .getByRole("button", {
      name: "終了境界の架空イベント",
      exact: true,
    })
    .click();
  await page
    .getByRole("list", { name: "終了境界の架空イベントの開催回" })
    .getByRole("button", { name: "QRを表示・管理", exact: true })
    .click();
  if (issue) {
    await button(page, "イベントQRを初回発行").click();
    await expect(
      page.getByAltText("終了境界の架空イベントの掲示用イベントQR"),
    ).toBeVisible();
  }
  await button(page, "印刷デザインを開く").click();
  const editor = page.getByRole("region", {
    name: "印刷デザイン",
    exact: true,
  });
  await expect(editor.getByLabel("見出し")).toBeEnabled();
  return { id, editor };
}

for (const check of ["refresh", "before", "after"] as const) {
  test(
    "an ended event locks poster output at " +
      check +
      " but keeps the plain QR downloadable",
    async ({ page }) => {
      const { id, editor } = await openBoundaryEditor(page, true);
      let checks = 0;
      const downloads: string[] = [];
      page.on("download", (d) => downloads.push(d.suggestedFilename()));
      await page.route(
        `**/api/v1/admin/event-occurrences/${id}/qr`,
        async (route) => {
          expect(route.request().method()).toBe("GET");
          const response = await route.fetch();
          const data = await response.json();
          expect(data.canModify).toBe(true);
          checks++;
          await route.fulfill({
            response,
            json: { ...data, canModify: check === "after" && checks === 1 },
          });
        },
      );
      await button(
        editor,
        check === "refresh" ? "現在のQRを確認" : printButton,
      ).click();
      await expect(editor.getByRole("alert")).toContainText(
        "印刷デザインの編集・保存はできません",
      );
      await expect(editor.getByLabel("見出し")).toBeDisabled();
      await expect(button(editor, printButton)).toBeDisabled();
      expect(checks).toBe(check === "after" ? 2 : 1);
      expect(downloads).toHaveLength(0);
      const image = page.waitForEvent("download");
      await button(page, "QR画像をダウンロード").click();
      expect((await image).suggestedFilename()).toMatch(/\.png$/);
      expect(downloads).toHaveLength(1);
    },
  );
}

test("a print editor opened before the occurrence ends locks and explains a server rejection", async ({
  page,
}) => {
  const { id, editor } = await openBoundaryEditor(page, false);
  await editor.getByLabel("見出し").fill("未保存の変更");
  await page.route(
    `**/api/v1/admin/event-occurrences/${id}/qr/print-design`,
    async (route) => {
      if (route.request().method() !== "PUT") return route.continue();
      await route.fulfill({
        status: 409,
        contentType: "application/problem+json",
        body: JSON.stringify({ code: "event_occurrence_ended" }),
      });
    },
  );
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByRole("alert")).toContainText(
    "印刷デザインの編集・保存はできません",
  );
  await expect(editor.getByLabel("見出し")).toBeDisabled();
  await expect(button(editor, "印刷設定を保存")).toBeDisabled();
});

test("print settings stay behind the desktop admin boundary", async ({
  page,
}) => {
  await signIn(page, "イベント担当者");
  const event =
    "/api/v1/admin/event-occurrences/00000000-0000-4000-8000-000000000123/qr";
  async function check(base: string, employee: string, status: number) {
    const collection = base + "/api/v1/admin/qr-print-backgrounds";
    const requestHeaders = { Origin: base, "X-Demo-Employee": employee };
    expect(
      (
        await page.request.get(collection, { headers: requestHeaders })
      ).status(),
    ).toBe(status);
    expect(
      (
        await page.request.get(
          collection + "/00000000-0000-4000-8000-000000000123",
          { headers: requestHeaders },
        )
      ).status(),
    ).toBe(status);
    expect(
      (
        await page.request.post(collection + "?name=Demo", {
          headers: { ...requestHeaders, "Content-Type": "image/png" },
          data: Buffer.from([1, 2]),
        })
      ).status(),
    ).toBe(status);
    expect(
      (
        await page.request.delete(
          collection + "/00000000-0000-4000-8000-000000000123",
          {
            headers: requestHeaders,
          },
        )
      ).status(),
    ).toBe(status);
    for (const qr of [attendanceQr, event]) {
      const path = base + qr + "/print-design";
      const headers = { Origin: base, "X-Demo-Employee": employee };
      expect((await page.request.get(path, { headers })).status()).toBe(status);
      expect(
        (await page.request.put(path, { headers, data: {} })).status(),
      ).toBe(status);
    }
  }
  await check(origin, "organizer", 403);
  await signIn(
    page,
    "管理者",
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess }),
  );
  await expect(button(page, "出社打刻用QR")).toHaveCount(0);
  await check(limitedOrigin, "admin", 404);
});

test("deleting a selected background preserves changes typed while the deletion is pending", async ({
  page,
}) => {
  await signIn(page);
  await button(page, "出社打刻用QR").click();
  await button(page, "印刷デザインを開く").click();
  const editor = page.getByRole("region", {
    name: "印刷デザイン",
    exact: true,
  });
  const id = await registerBackground(page, editor);
  await editor.getByText("登録済みの背景画像を管理").click();
  await button(editor, "「架空の背景」を削除").click();
  await expect(
    editor.getByRole("img", { name: "削除対象: 架空の背景" }),
  ).toBeVisible();
  const headline = editor.getByLabel("見出し");
  const path = "/api/v1/admin/qr-print-backgrounds/" + id;
  let release!: () => void;
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route("**" + path, async (route) => {
    if (route.request().method() !== "DELETE") return route.continue();
    await held;
    await route.continue();
  });
  try {
    const deleting = page.waitForRequest(
      (request) =>
        request.method() === "DELETE" &&
        new URL(request.url()).pathname === path,
    );
    await button(editor, "削除を確定").click();
    await deleting;
    await expect(button(editor, "印刷設定を保存")).toBeDisabled();
    await headline.fill("削除の応答待ちに変更した見出し");
  } finally {
    release();
  }
  await expect(editor.getByText("背景画像を削除しました。")).toBeVisible();
  await expect(editor.getByLabel("使用する背景")).toHaveValue("");
  await expect(headline).toHaveValue("削除の応答待ちに変更した見出し");
  await button(editor, "印刷設定を保存").click();
  await expect(editor.getByText("印刷設定を保存しました。")).toBeVisible();
  await button(page, "印刷デザインを閉じる").click();
  await button(page, "印刷デザインを開く").click();
  await expect(headline).toHaveValue("削除の応答待ちに変更した見出し");
});
