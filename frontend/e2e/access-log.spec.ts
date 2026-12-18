import { gate } from "./gate";
import { Buffer } from "node:buffer";
import type { Locator, Page } from "@playwright/test";
import {
  expect,
  test,
  normalLink,
  origin,
  limitedOrigin,
  limitedAccess,
  runDisposableSql,
} from "./support";

const period = "通行日時：2099/06/11 00:00 ～ 2099/06/20 23:59";
const sampleCsv = [
  period,
  "通行日時,通行内容,個人番号",
  "2099/06/18 00:05,入室,DEMO-CARD-A-1",
  "2099/06/18 00:10,入室,DEMO-CARD-A-1",
  "2099/06/18 08:59,入室,DEMO-CARD-A-2",
  "2099/06/18 08:30,入室,DEMO-CARD-C-1",
  "2099/06/18 10:01,入室,DEMO-CARD-D-1",
  "2099/06/18 07:50,入室,DEMO-CARD-B-1",
  "2099/06/18 07:30,入室,UNKNOWN-DEMO-CARD",
  "2099/06/19 10:00,入室,DEMO-CARD-C-1",
  "2099/06/17 08:00,入室,DEMO-CARD-A-1",
  "2099/06/20 08:00,入室,DEMO-CARD-C-1",
].join("\r\n");

const imports = "/api/v1/admin/access-log-imports";
const reconcile = "/api/v1/access-log-reconciliation";
const upload = {
  name: "fictional-access.csv",
  mimeType: "text/csv",
  buffer: Buffer.from(sampleCsv, "utf8"),
};

async function prepareAccessLogs(page: Page) {
  await page.goto(normalLink);
  await page
    .getByRole("button", { name: "閲覧範囲付き管理者", exact: true })
    .click();
  await expect(page.locator(".identity strong")).toHaveText(
    "閲覧範囲付き管理者",
  );
  const seeded = await page.request.post(imports, {
    headers: {
      Origin: origin,
      "X-Demo-Employee": "scoped-admin",
      "Content-Type": "text/csv",
    },
    data: sampleCsv,
  });
  expect(seeded.ok()).toBe(true);
}

async function expectReadableFilter(filter: Locator) {
  const colors = await filter.evaluate((button) => {
    const style = getComputedStyle(button);
    return { background: style.backgroundColor, text: style.color };
  });
  expect.soft(colors.background).not.toBe("rgba(0, 0, 0, 0)");
  expect.soft(colors.background).not.toBe(colors.text);
  function luminance(rgb: string) {
    const [red, green, blue] = (rgb.match(/\d+/g) ?? []).map((channel) => {
      const value = Number(channel) / 255;
      return value <= 0.04045
        ? value / 12.92
        : ((value + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
  }
  const [dark, light] = [colors.background, colors.text]
    .map(luminance)
    .sort((a, b) => a - b);
  expect.soft((light + 0.05) / (dark + 0.05)).toBeGreaterThanOrEqual(4.5);
}

test("administrator imports fictional CSV while reconciliation stays inside the assigned scope", async ({
  page,
}) => {
  runDisposableSql(`
    INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at) VALUES
      ('00000000-0000-4000-8000-000000000001', '2099-06-18', '2099-06-18T09:00:00+09:00'),
      ('00000000-0000-4000-8000-000000000004', '2099-06-18', '2099-06-18T11:00:00+09:00'),
      ('00000000-0000-4000-8000-000000000009', '2099-06-18', '2099-06-18T10:00:00+09:00'),
      ('00000000-0000-4000-8000-000000000008', '2099-06-19', '2099-06-19T09:59:01+09:00'),
      ('00000000-0000-4000-8000-000000000001', '2099-06-17', '2099-06-17T08:00:00+09:00'),
      ('00000000-0000-4000-8000-000000000001', '2099-06-10', '2099-06-10T08:00:00+09:00');
  `);
  await page.goto(normalLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "入館照合", exact: true }).click();
  await expect(page.getByText(/照合結果を閲覧するには/)).toBeVisible();
  await page.getByLabel("入館履歴CSV").setInputFiles(upload);
  await page.getByRole("button", { name: "CSVを取り込む" }).click();
  const history = page.getByRole("list", { name: "入館CSVの取込履歴" });
  await expect(history).toContainText("2099-06-11 ～ 2099-06-20");
  await expect(history).toContainText("未解決カード: 1枚");
  await expect(page.getByText(/照合結果を閲覧するには/)).toBeVisible();

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "法人営業部長", exact: true }).click();
  await page.getByRole("button", { name: "入館照合", exact: true }).click();
  await page.getByLabel("照合開始日").fill("2099-06-10");
  await page.getByLabel("照合終了日").fill("2099-06-20");
  await page.getByRole("button", { name: "照合する" }).click();
  const results = page.getByRole("region", { name: "打刻と入館の照合結果" });
  await page.getByRole("button", { name: /すべて（/ }).click();
  await expect(results.getByText("社員A", { exact: true })).toBeVisible();
  const employeeCRows = results
    .getByRole("article")
    .filter({ hasText: "社員C" });
  await expect(employeeCRows).toHaveCount(2);
  await expect(
    employeeCRows.filter({ hasText: "2099年6月18日" }),
  ).toContainText("入館記録あり・打刻なし");
  await expect(
    employeeCRows.filter({ hasText: "2099年6月19日" }),
  ).toContainText("一致");
  const employeeARow = results
    .getByRole("article")
    .filter({ hasText: "社員A" });
  await expect(employeeARow).toContainText("00:05:00");
  const employeeDRow = results
    .getByRole("article")
    .filter({ hasText: "社員D" });
  await expect(employeeDRow).toContainText("打刻が初回入館より1分以上早い");
  const managerRow = results
    .getByRole("article")
    .filter({ hasText: "法人営業部長" });
  await expect(managerRow).toContainText("打刻あり・入館記録なし");
  await expect(results.getByText("社員B", { exact: true })).toHaveCount(0);
  await expect(
    results.getByText("2099年6月17日", { exact: false }),
  ).toHaveCount(0);
  await expect(results).not.toContainText("UNKNOWN-DEMO-CARD");
  await expect(results).not.toContainText("未解決カード");
  const all = page.getByRole("button", { name: /すべて（/ });
  const mismatches = page.getByRole("button", { name: /違いがあるもの（/ });
  await page.setViewportSize({ width: 1440, height: 1000 });
  for (const filter of [all, mismatches]) {
    if (filter === mismatches)
      await page.setViewportSize({ width: 390, height: 844 });
    await filter.click();
    await expect(filter).toHaveAttribute("aria-pressed", "true");
    await filter.hover();
    await expectReadableFilter(filter);
    await page.mouse.move(0, 0);
    await filter.focus();
    await expectReadableFilter(filter);
  }
  await expect(employeeCRows).toHaveCount(1);
  await expect(employeeCRows).toContainText("入館記録あり・打刻なし");
  await expect(page.getByRole("heading", { name: "取込履歴" })).toHaveCount(0);
  await expect(page.getByLabel("入館履歴CSV")).toHaveCount(0);

  const managerHeaders = {
    Origin: origin,
    "X-Demo-Employee": "manager",
    "Content-Type": "text/csv",
  };
  expect(
    (
      await page.request.get(origin + "/api/v1/admin/access-log-imports", {
        headers: managerHeaders,
      })
    ).status(),
  ).toBe(403);
  expect(
    (
      await page.request.post(origin + "/api/v1/admin/access-log-imports", {
        headers: managerHeaders,
        data: sampleCsv,
      })
    ).status(),
  ).toBe(403);

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page
    .getByRole("button", { name: "閲覧範囲付き管理者", exact: true })
    .click();
  const scoped = await page.request.get(
    origin + "/api/v1/access-log-reconciliation?from=2099-06-18&to=2099-06-19",
    {
      headers: { Origin: origin, "X-Demo-Employee": "scoped-admin" },
    },
  );
  expect(scoped.status()).toBe(200);
  const scopedRows = (await scoped.json()).rows as { displayName: string }[];
  expect(scopedRows.map((row) => row.displayName).sort()).toEqual(["社員D"]);

  const limitedLink =
    limitedOrigin + "/#" + new URLSearchParams({ access: limitedAccess });
  await page.goto(limitedLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  expect(
    (
      await page.request.get(
        limitedOrigin + "/api/v1/admin/access-log-imports",
        {
          headers: { "X-Demo-Employee": "admin" },
        },
      )
    ).status(),
  ).toBe(404);
  expect(
    (
      await page.request.post(
        limitedOrigin + "/api/v1/admin/access-log-imports",
        {
          headers: {
            Origin: limitedOrigin,
            "X-Demo-Employee": "admin",
            "Content-Type": "text/csv",
          },
          data: sampleCsv,
        },
      )
    ).status(),
  ).toBe(404);
});

test("a late import history cannot replace a manual range and revoked access clears previous reconciliation rows", async ({
  page,
}) => {
  await prepareAccessLogs(page);
  const held = gate();
  const started = gate();
  await page.route(
    "**" + imports,
    async (route) => {
      const response = await route.fetch();
      started.release();
      await held.wait;
      await route.fulfill({ response });
    },
    { times: 1 },
  );
  const from = page.getByLabel("照合開始日");
  const to = page.getByLabel("照合終了日");
  const results = page.getByRole("region", { name: "打刻と入館の照合結果" });
  try {
    await page.getByRole("button", { name: "入館照合", exact: true }).click();
    await started.wait;
    await from.fill("2099-06-18");
    await to.fill("2099-06-18");
    await page.getByRole("button", { name: "照合する" }).click();
    await expect(results.getByText("社員D", { exact: true })).toBeVisible();
  } finally {
    held.release();
  }
  await expect(
    page.getByRole("list", { name: "入館CSVの取込履歴" }),
  ).toContainText("2099-06-11 ～ 2099-06-20");
  await expect.soft(from).toHaveValue("2099-06-18");
  await expect.soft(to).toHaveValue("2099-06-18");
  await expect(results.getByText("社員D", { exact: true })).toBeVisible();
  await page.route(
    (url) => url.pathname === reconcile,
    async (route) => {
      await route.fulfill({
        status: 403,
        json: { code: "access_scope_required" },
      });
    },
    { times: 1 },
  );
  await page.getByRole("button", { name: "照合する" }).click();
  await expect(page.getByRole("alert")).toContainText(
    "照合結果の閲覧範囲が変わりました",
  );
  await expect(results).toHaveCount(0);
  await expect(page.getByText("社員D", { exact: true })).toHaveCount(0);
});

test("a delayed reconciliation cannot overwrite the rows after an import replaces the same period", async ({
  page,
}) => {
  await prepareAccessLogs(page);
  const started = gate();
  const held = gate();
  const finished = gate();
  await page.route(
    (url) => url.pathname === reconcile,
    async (route) => {
      const response = await route.fetch();
      started.release();
      await held.wait;
      try {
        await route.fulfill({ response });
      } finally {
        finished.release();
      }
    },
    { times: 1 },
  );
  const results = page.getByRole("region", { name: "打刻と入館の照合結果" });
  try {
    await page.getByRole("button", { name: "入館照合", exact: true }).click();
    await started.wait;
    await page.getByLabel("入館履歴CSV").setInputFiles({
      ...upload,
      buffer: Buffer.from(sampleCsv.replace("10:01", "10:11"), "utf8"),
    });
    await page.getByRole("button", { name: "CSVを取り込む" }).click();
    await expect(results).toContainText("10:11:00");
  } finally {
    held.release();
  }
  await finished.wait;
  await page.getByRole("button", { name: /すべて（/ }).click();
  await expect(results).toContainText("10:11:00");
  await expect(results).not.toContainText("10:01:00");
});

test("a failed history reload after a successful replacement never shows two active imports", async ({
  page,
}) => {
  await prepareAccessLogs(page);
  await page.getByRole("button", { name: "入館照合", exact: true }).click();
  const history = page.getByRole("list", { name: "入館CSVの取込履歴" });
  await expect(history.getByText("有効", { exact: true })).toHaveCount(1);
  const started = gate();
  const held = gate();
  await page.route("**" + imports, async (route) => {
    if (route.request().method() === "POST") {
      started.release();
      await held.wait;
      return route.continue();
    }
    await route.abort("failed");
  });
  const file = page.getByLabel("入館履歴CSV");
  await file.setInputFiles(upload);
  try {
    await page.getByRole("button", { name: "CSVを取り込む" }).click();
    await started.wait;
    await expect.soft(file).toBeDisabled();
  } finally {
    held.release();
  }
  const alert = page
    .getByRole("alert")
    .filter({ hasText: "接続を確認できません" });
  await expect(alert).toBeVisible();
  await expect(
    page.getByRole("status").filter({ hasText: "CSVを取り込みました" }),
  ).toBeVisible();
  await expect(history).toHaveCount(0);
  await expect
    .soft(history.getByText("有効", { exact: true }).nth(1))
    .toHaveCount(0);
  await expect(
    page.getByText("まだ入館CSVの取込履歴はありません。"),
  ).toHaveCount(0);
  await page.unroute("**" + imports);
  await alert.getByRole("button", { name: "もう一度試す" }).click();
  await expect(history.getByText("有効", { exact: true })).toHaveCount(1);
  await expect(history.getByText("置き換え済み", { exact: true })).toHaveCount(
    1,
  );
  await expect(file).toBeEnabled();
});

test("invalid reconciliation dates explain the required correction and allow exactly 62 days", async ({
  page,
}) => {
  await prepareAccessLogs(page);
  await page.getByRole("button", { name: "入館照合", exact: true }).click();
  const results = page.getByRole("region", { name: "打刻と入館の照合結果" });
  await expect(results).toContainText("社員D");
  let requests = 0;
  page.on("request", (request) => {
    if (new URL(request.url()).pathname === reconcile) requests++;
  });
  const from = page.getByLabel("照合開始日");
  const to = page.getByLabel("照合終了日");
  const submit = page.getByRole("button", { name: "照合する" });
  await from.fill("2099-05-01");
  for (const [end, message] of [
    ["", "開始日と終了日を入力してください。"],
    ["2099-04-30", "開始日は終了日以前にしてください。"],
    ["2099-07-02", "照合できる期間は最大62日です。"],
  ]) {
    await to.fill(end);
    await submit.click();
    await expect.soft(page.getByRole("alert")).toContainText(message);
    await expect(results).toHaveCount(0);
    await expect(
      page.getByRole("button", { name: "もう一度試す" }),
    ).toHaveCount(0);
  }
  expect(requests).toBe(0);
  await to.fill("2099-07-01");
  const accepted = page.waitForResponse(
    (response) => new URL(response.url()).pathname === reconcile,
  );
  await submit.click();
  expect((await accepted).status()).toBe(200);
  await expect(page.getByRole("alert")).toHaveCount(0);
  await expect(results).toContainText("社員D");
  expect(requests).toBe(1);
});

test("a lost import response invalidates the old comparison and reloads history without another upload", async ({
  page,
}) => {
  await prepareAccessLogs(page);
  await page.getByRole("button", { name: "入館照合", exact: true }).click();
  const history = page.getByRole("list", { name: "入館CSVの取込履歴" });
  const results = page.getByRole("region", { name: "打刻と入館の照合結果" });
  await expect(results).toContainText("10:01:00");
  let posts = 0;
  await page.route("**" + imports, async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    posts++;
    const accepted = await route.fetch();
    expect(accepted.ok()).toBeTruthy();
    await route.abort("failed");
  });
  await page.getByLabel("入館履歴CSV").setInputFiles({
    ...upload,
    buffer: Buffer.from(sampleCsv.replace("10:01", "10:11"), "utf8"),
  });
  const submit = page.getByRole("button", { name: "CSVを取り込む" });
  await submit.click();
  const alert = page
    .getByRole("alert")
    .filter({ hasText: "取込結果を確認できません" });
  await expect(alert).toBeVisible();
  await expect(results).toHaveCount(0);
  await expect(submit).toBeDisabled();
  await expect(history.getByText("有効", { exact: true })).toHaveCount(1);
  await expect(history.getByText("置き換え済み", { exact: true })).toHaveCount(
    1,
  );
  const read = page.waitForResponse(
    (r) => r.url().endsWith(imports) && r.request().method() === "GET",
  );
  await page.getByRole("button", { name: "取込履歴を更新" }).click();
  expect((await read).ok()).toBeTruthy();
  await page.getByRole("button", { name: "照合する" }).click();
  await expect(results).toContainText("10:11:00");
  await expect(results).not.toContainText("10:01:00");
  expect(posts).toBe(1);
});
