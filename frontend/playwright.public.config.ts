import { defineConfig, devices } from "@playwright/test";

export default defineConfig({
  fullyParallel: false,
  workers: 1,
  testDir: "./e2e/public-demo",
  reporter: "list",
  use: {
    baseURL: process.env.ATTENDANCE_TEST_ORIGIN,
    ...devices["Desktop Chrome"],
    viewport: { width: 1440, height: 1000 },
    browserName: "chromium",
    channel: process.platform === "win32" ? "msedge" : undefined,
    locale: "ja-JP",
  },
});
