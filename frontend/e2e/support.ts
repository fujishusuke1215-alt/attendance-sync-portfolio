import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { expect, test as base, type Page } from "@playwright/test";

function required(name: string): string {
  const value = process.env[name];
  if (!value)
    throw new Error("Run npm run test:e2e for an isolated test instance.");
  return value;
}

export const origin = required("ATTENDANCE_TEST_ORIGIN");
export const access = required("ATTENDANCE_TEST_ACCESS");
export const limitedOrigin = required("ATTENDANCE_TEST_LIMITED_ORIGIN");
export const limitedAccess = required("ATTENDANCE_TEST_LIMITED_ACCESS");
export const normalLink = origin + "/#" + new URLSearchParams({ access });
export const checkIns = "/api/v1/me/check-ins";
export const attendanceQr = "/api/v1/admin/attendance-qr";

export function qrLink(qr: string) {
  return origin + "/qr-check-in#" + new URLSearchParams({ access, qr });
}

const database = required("ATTENDANCE_TEST_DB_NAME");
const container = required("ATTENDANCE_TEST_DB_CONTAINER");
if (
  !/^attendance_preview_[0-9a-f]{24}$/.test(database) ||
  !/^[0-9a-f]{64}$/.test(container)
) {
  throw new Error("A disposable preview database is required.");
}

const resetSql = [
  "../../backend/src/test/resources/reset-demo-data.sql",
  "../../backend/src/main/resources/db/dev/V3__seed_demo_organization.sql",
  "../../backend/src/main/resources/db/dev/V9__seed_demo_event_organizers.sql",
  "../../backend/src/main/resources/db/dev/V100__seed_demo_access_log_holiday.sql",
  "../../backend/src/main/resources/db/dev/V101__seed_demo_organization_sync.sql",
  "../../backend/src/main/resources/db/dev/V102__fictionalize_demo_organization.sql",
]
  .map((file) => readFileSync(new URL(file, import.meta.url), "utf8"))
  .join("\n");

export function runDisposableSql(sql: string) {
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-i",
      container,
      "psql",
      "-X",
      "-v",
      "ON_ERROR_STOP=1",
      "-U",
      "attendance_preview",
      "-d",
      database,
      "--single-transaction",
      "-f",
      "-",
    ],
    {
      input: sql,
      timeout: 10000,
      encoding: "utf8",
      windowsHide: true,
    },
  );
  if (result.status !== 0)
    throw new Error(
      "Could not prepare the disposable test DB. " +
        (result.stderr || result.error?.message || ""),
    );
}

export function queryDisposableSql(sql: string): string {
  const result = spawnSync(
    "docker",
    [
      "exec",
      container,
      "psql",
      "-X",
      "-v",
      "ON_ERROR_STOP=1",
      "-U",
      "attendance_preview",
      "-d",
      database,
      "-At",
      "-c",
      sql,
    ],
    { timeout: 10000, encoding: "utf8", windowsHide: true },
  );
  if (result.status !== 0)
    throw new Error("Could not read the disposable demo DB.");
  return result.stdout.trim();
}

export function runOneShotBatch(): string {
  const runtimeEnvironment = JSON.parse(
    required("ATTENDANCE_TEST_BATCH_RUNTIME_ENV"),
  ) as Record<string, string>;
  const safeEnvironment = Object.fromEntries(
    Object.entries(process.env).filter(
      ([key]) =>
        !/^(?:SPRING_|SERVER_|ATTENDANCE_|JAVA_TOOL_OPTIONS$|_JAVA_OPTIONS$|JDK_JAVA_OPTIONS$)/i.test(
          key,
        ),
    ),
  );
  const result = spawnSync(
    required("ATTENDANCE_TEST_BATCH_JAVA"),
    [
      "-jar",
      required("ATTENDANCE_TEST_BATCH_JAR"),
      "--spring.config.location=classpath:/",
      "--spring.profiles.active=dev,zac-mock",
      "--spring.main.web-application-type=none",
      "--attendance.zac-mock.base-url=" +
        required("ATTENDANCE_TEST_BATCH_MOCK_URL"),
      "--attendance.zac-batch.run-once=true",
    ],
    {
      env: {
        ...safeEnvironment,
        ...runtimeEnvironment,
        ATTENDANCE_DB_URL: required("ATTENDANCE_TEST_BATCH_DB_URL"),
        ATTENDANCE_DB_USER: required("ATTENDANCE_TEST_BATCH_DB_USER"),
        ATTENDANCE_DB_PASSWORD: required("ATTENDANCE_TEST_BATCH_DB_PASSWORD"),
      },
      timeout: 90000,
      encoding: "utf8",
      windowsHide: true,
    },
  );
  if (result.error || result.status !== 0)
    throw new Error("The local one-shot batch did not complete successfully.");
  const summary = result.stdout.match(/^ZAC_BATCH_DEMO_RESULT .+$/m)?.[0];
  if (!summary)
    throw new Error("The local one-shot batch returned no result summary.");
  return summary;
}

export const test = base.extend<{
  resetDemoData: void;
  activeQr: { token: string; link: string };
}>({
  page: async ({ page }, use) => {
    await page.context().clearCookies();
    if (process.env.ATTENDANCE_TEST_PUBLIC_DEMO !== "true") {
      const unlocked = await page.request.post(`${origin}/demo/unlock`, {
        headers: { Origin: origin },
        data: { key: access },
      });
      if (!unlocked.ok())
        throw new Error(
          `Could not open the demo session (HTTP ${unlocked.status()}).`,
        );
      const signedOut = await page.request.post(`${origin}/demo/session`, {
        headers: { Origin: origin },
        data: { employee: null },
      });
      if (!signedOut.ok())
        throw new Error("Could not reset the test account selection.");
    }
    await use(page);
  },
  resetDemoData: [
    async ({}, use) => {
      runDisposableSql(resetSql);
      await use();
    },
    { auto: true },
  ],
  activeQr: async ({ resetDemoData: _resetDemoData, request }, use) => {
    const backend = required("ATTENDANCE_TEST_BACKEND_ORIGIN");
    if (!/^http:\/\/127\.0\.0\.1:[0-9]+$/.test(backend))
      throw new Error("A disposable loopback Java backend is required.");
    const response = await request.post(backend + attendanceQr, {
      headers: {
        Authorization: "Bearer " + required("ATTENDANCE_TEST_ADMIN_TOKEN"),
      },
    });
    expect(response.status()).toBe(201);
    const { current } = (await response.json()) as {
      current: { token: string };
    };
    await use({ token: current.token, link: qrLink(current.token) });
  },
});

export { expect };

export async function chooseDemoAccount(page: Page, name: string) {
  const accounts = page.locator("details.demo-account-list");
  const switchAccount = page.getByRole("button", {
    name: "社員を切り替える",
    exact: true,
  });
  const state = await Promise.race([
    accounts.waitFor({ state: "visible" }).then(() => "chooser" as const),
    switchAccount.waitFor({ state: "visible" }).then(() => "session" as const),
  ]);

  if (state === "session") {
    await switchAccount.click();
    await accounts.waitFor({ state: "visible" });
  }

  if (
    !(await accounts.evaluate(
      (element) => (element as HTMLDetailsElement).open,
    ))
  )
    await accounts.locator("summary").click();
  await accounts.getByRole("button", { name, exact: true }).click();
}

export function select(page: Page, employee: "A" | "B") {
  return page
    .locator("details.demo-account-list")
    .getByRole("button", { name: "社員" + employee, exact: true });
}

export function resultTime(page: Page) {
  return page.locator(".notice-success time");
}
