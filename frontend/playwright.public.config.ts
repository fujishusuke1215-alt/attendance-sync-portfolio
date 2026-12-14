import { defineConfig, devices } from "@playwright/test";

export default defineConfig({
  fullyParallel: false,
  workers: 1,
  testDir: "./e2e",
  testMatch: "**/public-demo.spec.ts",
  reporter: "list",
  use: {
    baseURL: process.env.ATTENDANCE_TEST_ORIGIN,
    ...devices["Desktop Chrome"],
    browserName: "chromium",
    channel: process.platform === "win32" ? "msedge" : undefined,
    locale: "ja-JP",
  },
});
