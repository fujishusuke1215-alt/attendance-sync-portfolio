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
  await expect(page.getByText(/社員名簿との照合が済むまでは/)).toBeVisible();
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
  await page
    .getByRole("button", { name: "社員名簿の取り込み", exact: true })
    .click();
  await page
    .getByRole("button", { name: "社員名簿を取り込む", exact: true })
    .click();
  const result = page.getByRole("status", { name: "社員名簿の取り込み結果" });
  await expect(result).toContainText("社員番号と結び付けたアカウント: 1件");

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
