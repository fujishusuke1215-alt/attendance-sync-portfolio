import {
  expect,
  test as base,
  type BrowserContext,
  type Page,
} from "@playwright/test";

// The application reserves one PostgreSQL schema per browser. Return each slot
// independently of the test that exercises the visible reset-and-restart flow.
function localOrigin() {
  const origin = process.env.ATTENDANCE_TEST_ORIGIN;
  if (!origin || !/^http:\/\/127\.0\.0\.1:\d+$/.test(origin))
    throw new Error(
      "Use the disposable server started by test-public-demo.ps1.",
    );
  return origin;
}

async function releaseWorkspace(context: BrowserContext) {
  const origin = localOrigin();
  const reset = await context.request.post(origin + "/demo/reset", {
    headers: { Origin: origin },
    maxRedirects: 0,
  });
  expect(reset.status(), "Release this browser's test workspace").toBe(204);
}

export const test = base.extend({
  page: async ({ page }, use) => {
    localOrigin();
    await use(page);
    await releaseWorkspace(page.context());
  },
});

export async function closeIsolatedBrowser(context: BrowserContext) {
  try {
    await releaseWorkspace(context);
  } finally {
    await context.close();
  }
}

export async function chooseAccount(page: Page, name: string) {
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

export async function freshSession(page: Page) {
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

export async function resetWorkspace(page: Page) {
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

export async function beginFreshWorkspace(page: Page) {
  await Promise.all([freshSession(page), page.goto("/demo/start")]);
  // Playwright supplies a new context. A resume prompt here would indicate a leaked workspace.
  await expect(
    page.getByRole("heading", { name: "出社ノートを試す" }),
  ).toBeVisible();
}

export async function switchAccount(page: Page, name: string) {
  const switchButton = page.getByRole("button", { name: "社員を切り替える" });
  await expect(switchButton).toBeVisible();
  await switchButton.click();
  await chooseAccount(page, name);
}
