import { expect, test } from "./support";

test("QR-first ZAC-pending identity keeps its check-in history after organization sync", async ({
  page,
  activeQr,
}) => {
  await page.goto(activeQr.link);
  await page
    .getByRole("button", { name: "架空の新入社員", exact: true })
    .click();
  await expect(page.locator(".notice-success")).toContainText(
    "出社を記録しました",
  );
  await expect(page.locator(".notice-quiet[role='status']")).toContainText(
    "ZAC連携待ちです",
  );
  const firstPunch = await page
    .locator(".notice-success time")
    .getAttribute("datetime");
  expect(firstPunch).toBeTruthy();

  await page.getByRole("button", { name: "月別履歴", exact: true }).click();
  await expect(page.locator(".records time").first()).toHaveAttribute(
    "datetime",
    firstPunch!,
  );

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "権限管理", exact: true }).click();
  await page.getByRole("button", { name: "組織同期", exact: true }).click();
  await page
    .getByRole("button", { name: "架空データを同期", exact: true })
    .click();
  const result = page.getByRole("status", { name: "組織同期の結果" });
  await expect(result).toContainText("連携待ちIDの紐付け: 1件");

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page
    .getByRole("button", { name: "架空の新入社員", exact: true })
    .click();
  await expect(page.getByRole("button", { name: "権限管理" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "出欠管理" })).toHaveCount(0);
  await page.getByRole("button", { name: "月別履歴", exact: true }).click();
  await expect(page.locator(".records time").first()).toHaveAttribute(
    "datetime",
    firstPunch!,
  );
});
