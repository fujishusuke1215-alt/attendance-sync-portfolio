import { gate } from "./gate";
import type { Page, Request } from "@playwright/test";
import {
  chooseDemoAccount,
  expect,
  test,
  origin,
  checkIns,
  qrLink,
  normalLink,
  select,
  resultTime,
  runDisposableSql,
  queryDisposableSql,
} from "./support";

function isPunch(request: Request) {
  return (
    request.method() === "POST" && new URL(request.url()).pathname === checkIns
  );
}

function countPunches(page: Page) {
  const punches: Request[] = [];
  page.on("request", (request) => {
    if (isPunch(request)) punches.push(request);
  });
  return () => punches.length;
}

function punchFeedback(page: Page) {
  return page.locator(".punch-card");
}

test("a new identity does not inherit a stale employee email before snapshot linking", async ({
  page,
  activeQr,
}) => {
  runDisposableSql(
    "UPDATE employees SET source_email_normalized = 'new.hire@example.invalid' " +
      "WHERE id = '00000000-0000-4000-8000-000000000001'",
  );

  await page.goto(activeQr.link);
  await page.getByRole("button", { name: "架空の新入社員" }).click();
  await expect(
    page.getByText(
      "社員名簿との照合が済むまでは、出社打刻と自分の履歴だけを利用できます。",
    ),
  ).toBeVisible();
  await expect(page.getByText("出社を記録しました")).toBeVisible();
  const originalTime = (await resultTime(page).getAttribute("datetime"))!;

  runDisposableSql(`
    DO $assert$
    BEGIN
      IF NOT EXISTS (
        SELECT 1 FROM employee_external_identities
        WHERE tenant_id = '10000000-0000-4000-8000-000000000001'
          AND object_id = '20000000-0000-4000-8000-000000000011'
          AND state = 'pending' AND employee_id IS NULL
      ) THEN RAISE EXCEPTION 'new external identity was not pending'; END IF;
      IF EXISTS (
        SELECT 1 FROM attendance_check_ins
        WHERE employee_id = '00000000-0000-4000-8000-000000000001'
      ) THEN RAISE EXCEPTION 'new identity punch was assigned to employee A'; END IF;
    END $assert$;
  `);

  const backend = process.env.ATTENDANCE_TEST_BACKEND_ORIGIN;
  const adminToken = process.env.ATTENDANCE_TEST_ADMIN_TOKEN;
  if (!backend || !adminToken)
    throw new Error("A disposable loopback Java backend is required.");
  const sync = await page.request.post(
    backend + "/api/v1/admin/organization-sync",
    {
      headers: { Authorization: "Bearer " + adminToken },
      data: {},
    },
  );
  expect(sync.status()).toBe(200);
  expect((await sync.json()).externalIdentitiesLinked).toBe(1);

  runDisposableSql(`
    DO $assert$
    DECLARE pending_employee uuid; snapshot_employee uuid;
    BEGIN
      SELECT employee_id INTO pending_employee FROM employee_external_identities
      WHERE tenant_id = '10000000-0000-4000-8000-000000000001'
        AND object_id = '20000000-0000-4000-8000-000000000011'
        AND state = 'linked';
      SELECT id INTO snapshot_employee FROM employees WHERE source_employee_code = 'DEMO-011';
      IF pending_employee IS NULL OR pending_employee <> snapshot_employee
        THEN RAISE EXCEPTION 'pending identity did not link to the snapshot employee'; END IF;
      IF EXISTS (
        SELECT 1 FROM attendance_check_ins
        WHERE employee_id = '00000000-0000-4000-8000-000000000001'
      ) THEN RAISE EXCEPTION 'employee A received the new identity punch'; END IF;
      IF (SELECT count(*) FROM attendance_check_ins WHERE employee_id = pending_employee) <> 1
        THEN RAISE EXCEPTION 'new employee does not have exactly one inherited punch'; END IF;
    END $assert$;
  `);

  await page.reload();
  await expect(
    page.getByText(
      "社員名簿との照合が済むまでは、出社打刻と自分の履歴だけを利用できます。",
    ),
  ).toHaveCount(0);
  await page.getByRole("button", { name: "月別履歴" }).click();
  await expect(page.locator(".records li")).toHaveCount(1);
  await expect(page.locator(".records time")).toHaveAttribute(
    "datetime",
    originalTime,
  );
});

test("QR resumes after login, rescans return the original time, and histories stay separate", async ({
  page,
  activeQr,
}) => {
  const count = countPunches(page);
  await page.goto(activeQr.link);
  await expect(select(page, "A")).toBeVisible();
  await expect(page).not.toHaveURL(/access=/);
  expect(count()).toBe(0);

  await page.reload();
  await expect(select(page, "A")).toBeVisible();
  expect(count()).toBe(0);

  const created = page.waitForResponse((response) =>
    isPunch(response.request()),
  );
  await select(page, "A").evaluate((button: HTMLButtonElement) => {
    button.click();
    button.click();
  });
  expect((await created).status()).toBe(201);
  await expect(page.getByText("出社を記録しました")).toBeVisible();
  await expect(page).toHaveURL(origin + "/");
  const timeA = (await resultTime(page).getAttribute("datetime"))!;

  const repeated = page.waitForResponse((response) =>
    isPunch(response.request()),
  );
  await page.goto(activeQr.link);
  expect((await repeated).status()).toBe(200);
  await expect(page.getByText("今日は打刻済みです")).toBeVisible();
  await expect(resultTime(page)).toHaveAttribute("datetime", timeA);

  await page.reload();
  await expect(page.getByText("打刻済み", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "月別履歴" }).click();
  await expect(page.locator(".records time")).toHaveAttribute(
    "datetime",
    timeA,
  );
  await page.getByRole("button", { name: "前の月" }).click();
  await expect(page.getByText("この月の打刻はありません。")).toBeVisible();
  await page.getByRole("button", { name: "次の月" }).click();
  await expect(page.locator(".records time")).toHaveAttribute(
    "datetime",
    timeA,
  );
  expect(count()).toBe(2);

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await chooseDemoAccount(page, "社員B");
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "月別履歴" }).click();
  await expect(page.getByText("この月の打刻はありません。")).toBeVisible();
  expect(count()).toBe(2);

  const createdB = page.waitForResponse((response) =>
    isPunch(response.request()),
  );
  await page.goto(activeQr.link);
  expect((await createdB).status()).toBe(201);
  await expect(page.getByText("出社を記録しました")).toBeVisible();
  const timeB = (await resultTime(page).getAttribute("datetime"))!;
  expect(timeB).not.toBe(timeA);
  await page.getByRole("button", { name: "月別履歴" }).click();
  await expect(page.locator(".records time")).toHaveAttribute(
    "datetime",
    timeB,
  );

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await chooseDemoAccount(page, "社員A");
  await page.getByRole("button", { name: "月別履歴" }).click();
  await expect(page.locator(".records time")).toHaveAttribute(
    "datetime",
    timeA,
  );
  await expect(page.locator(".records time")).toHaveCount(1);
  expect(count()).toBe(3);
});

test("ordinary sign-in and reading today or history issue no check-in", async ({
  page,
  activeQr,
}) => {
  const count = countPunches(page);
  await page.goto(normalLink + "&qr=" + activeQr.token);
  await chooseDemoAccount(page, "社員A");
  await expect(page.getByRole("heading", { name: "今日の出社" })).toBeVisible();
  await page.getByRole("button", { name: "月別履歴" }).click();
  await expect(page.getByText("この月の打刻はありません。")).toBeVisible();
  await page.getByRole("button", { name: "今日の出社" }).click();
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
  await expect(punchFeedback(page)).toHaveCount(0);
  expect(count()).toBe(0);
});

test("malformed and invalid QR show recovery instructions", async ({
  page,
  activeQr,
}) => {
  const count = countPunches(page);
  await page.goto(qrLink("bad"));
  await chooseDemoAccount(page, "社員A");
  await expect(punchFeedback(page).getByRole("alert")).toContainText(
    "QRの形式が正しくありません",
  );
  expect(count()).toBe(0);

  const wrong = (activeQr.token === "X".repeat(22) ? "Y" : "X").repeat(22);
  const rejected = page.waitForResponse((response) =>
    isPunch(response.request()),
  );
  await page.goto(qrLink(wrong));
  expect((await rejected).status()).toBe(410);
  await expect(punchFeedback(page).getByRole("alert")).toContainText(
    "読み取り直してください",
  );
  await expect(page.getByRole("button", { name: "もう一度試す" })).toHaveCount(
    0,
  );
  expect(count()).toBe(1);
});

test("a lost check-in response can be retried for the original employee", async ({
  page,
  activeQr,
}) => {
  await page.goto(normalLink);
  await chooseDemoAccount(page, "社員A");
  await expect(page.getByText("未打刻", { exact: true })).toBeVisible();

  let original: string | undefined;
  await page.route(
    "**" + checkIns,
    async (route) => {
      const upstream = await route.fetch();
      expect(upstream.status()).toBe(201);
      original = (await upstream.json()).checkedAt;
      await route.abort("failed");
    },
    { times: 1 },
  );
  await page.goto(activeQr.link);
  await expect(punchFeedback(page).getByRole("alert")).toContainText(
    "接続を確認できません",
  );
  expect(original).toBeTruthy();

  const repeated = page.waitForResponse((response) =>
    isPunch(response.request()),
  );
  await page.getByRole("button", { name: "もう一度試す" }).click();
  expect((await repeated).status()).toBe(200);
  await expect(resultTime(page)).toHaveAttribute("datetime", original!);
});

test("skip link preserves a pending QR and a retry after JST midnight cannot record another day", async ({
  page,
  activeQr,
}) => {
  await page.clock.setFixedTime(new Date("2026-12-31T14:59:59Z"));
  await page.goto(activeQr.link);
  const chooser = page.locator("details.demo-account-list");
  await expect(chooser).toBeVisible();
  await page.getByRole("link", { name: "本文へスキップ" }).focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("main")).toBeFocused();
  expect(new URL(page.url()).pathname).toBe("/qr-check-in");
  const fragment = new URLSearchParams(new URL(page.url()).hash.slice(1));
  expect(fragment.get("qr") === activeQr.token).toBeTruthy();
  expect(fragment.has("access")).toBe(false);

  const count = countPunches(page);
  await page.route(
    "**" + checkIns,
    async (route) => {
      const response = await route.fetch();
      expect(response.status()).toBe(201);
      await route.abort("failed");
    },
    { times: 1 },
  );
  await chooseDemoAccount(page, "社員A");
  await expect(punchFeedback(page).getByRole("alert")).toContainText(
    "接続を確認できません",
  );
  await page.clock.setFixedTime(new Date("2026-12-31T15:00:00Z"));
  await punchFeedback(page)
    .getByRole("button", { name: "もう一度試す" })
    .click();
  await expect(punchFeedback(page).getByRole("alert")).toContainText(
    "日本時間の日付が変わりました",
  );
  await expect(punchFeedback(page).getByRole("alert")).toContainText(
    "月別履歴",
  );
  expect(count()).toBe(1);
  await page.goto(activeQr.link);
  await expect(
    punchFeedback(page).getByText("今日は打刻済みです"),
  ).toBeVisible();
  expect(count()).toBe(2);
});

test("reloading while a submission is in flight does not send it again", async ({
  page,
  activeQr,
}) => {
  const count = countPunches(page);
  const held = gate();
  const waiting = gate();
  await page.route(
    "**" + checkIns,
    async (route) => {
      waiting.release();
      await held.wait;
      await route.abort().catch(() => {});
    },
    { times: 1 },
  );

  try {
    await page.goto(activeQr.link);
    await chooseDemoAccount(page, "社員A");
    await waiting.wait;
    await expect(punchFeedback(page)).toContainText("出社を記録しています");
    await expect(page).toHaveURL(origin + "/");
    await page.reload();
    await expect(page.getByText("未打刻", { exact: true })).toBeVisible();
    expect(count()).toBe(1);
  } finally {
    held.release();
  }
});

async function dropLoginResponse(page: Page, link: string) {
  await page.goto(link);
  await expect(select(page, "A")).toBeVisible();
  await page.route(
    "**/demo/session",
    async (route) => {
      const upstream = await route.fetch();
      expect(upstream.status()).toBe(200);
      await route.abort("failed");
    },
    { times: 1 },
  );
  await chooseDemoAccount(page, "社員A");
  await expect(page.getByRole("alert")).toContainText("接続を確認できません");
}

test("a reload after a lost login response continues the pending QR for the chosen identity", async ({
  page,
  activeQr,
}) => {
  const count = countPunches(page);
  await dropLoginResponse(page, activeQr.link);
  expect(count()).toBe(0);
  await page.reload();
  await expect(page.getByText("出社を記録しました")).toBeVisible();
  expect(count()).toBe(1);
});

test("a pending QR cannot resume for a different employee after reload", async ({
  page,
  activeQr,
  context,
}) => {
  const count = countPunches(page);
  await dropLoginResponse(page, activeQr.link);
  const other = await context.newPage();
  await other.goto(normalLink);
  await other.getByRole("button", { name: "社員を切り替える" }).click();
  await chooseDemoAccount(other, "社員B");
  await expect(other.locator(".identity strong")).toHaveText("社員B");

  await page.reload();
  await expect(page.locator(".identity strong")).toHaveText("社員B");
  expect(count()).toBe(0);
  await expect(page).toHaveURL(origin + "/demo/start");
});

test("a tab cannot submit or read as a different employee after a session switch", async ({
  page,
  activeQr,
  context,
}) => {
  const held = gate();
  const waiting = gate();
  await page.route(
    "**" + checkIns,
    async (route) => {
      waiting.release();
      await held.wait;
      try {
        await route.continue();
      } catch {
        // A shared-session change returns this tab to the entry page and can
        // cancel the in-flight request before it reaches the API.
      }
    },
    { times: 1 },
  );

  try {
    await page.goto(activeQr.link);
    await chooseDemoAccount(page, "社員A");
    await waiting.wait;
    const other = await context.newPage();
    await other.goto(normalLink);
    await other.getByRole("button", { name: "社員を切り替える" }).click();
    await chooseDemoAccount(other, "社員B");
    await expect(other.locator(".identity strong")).toHaveText("社員B");
    held.release();

    await expect(page).toHaveURL(origin + "/demo/start");
    const staleIdentity = await page.request.post(origin + checkIns, {
      headers: { Origin: origin, "X-Demo-Employee": "a" },
      data: { qrToken: activeQr.token },
    });
    expect(staleIdentity.status()).toBe(401);
    expect(
      queryDisposableSql("SELECT count(*) FROM attendance_check_ins"),
    ).toBe("0");
  } finally {
    held.release();
  }
});

test("small and desktop viewports fit without horizontal overflow", async ({
  page,
  activeQr,
}) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await page.goto(activeQr.link);
  await chooseDemoAccount(page, "社員A");
  await expect(punchFeedback(page)).toBeVisible();
  await page.getByRole("button", { name: "月別履歴" }).click();
  await expect(page.getByRole("heading", { name: "月別履歴" })).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(320);
  await page.setViewportSize({ width: 1280, height: 800 });
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(1280);
});
