import { expect, limitedOrigin, normalLink, origin, test } from "./support";

test("administrator can run the fictional organization snapshot from permission management", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 820 });
  await page.goto(normalLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "権限管理", exact: true }).click();
  await page
    .getByRole("button", { name: "社員名簿の取り込み", exact: true })
    .click();

  await expect(
    page.getByText(
      /架空の社員と部署の名簿を取り込みます。実際のZACには接続しません/,
    ),
  ).toBeVisible();
  await page
    .getByRole("button", { name: "社員名簿を取り込む", exact: true })
    .click();
  const result = page.getByRole("status", { name: "社員名簿の取り込み結果" });
  await expect(result).toContainText("社員名簿を取り込みました。");
  await expect(result).toContainText("社員: 14人を処理");
  await expect(result).toContainText("部署: 12件を処理");
  await expect(result).toContainText("自動閲覧範囲の追加: 0件");

  await page
    .getByRole("button", { name: "社員名簿を取り込む", exact: true })
    .click();
  await expect(result).toContainText("自動閲覧範囲の追加: 0件");
  const directoryResponse = await page.request.get(
    origin + "/api/v1/admin/permissions",
    { headers: { Origin: origin, "X-Demo-Employee": "admin" } },
  );
  expect(directoryResponse.status()).toBe(200);
  const directory = (await directoryResponse.json()) as {
    employees: { displayName: string }[];
  };
  expect(
    directory.employees.filter(
      ({ displayName }) => displayName === "同期サンプル社員",
    ),
  ).toHaveLength(1);

  await page.getByRole("button", { name: "社員を切り替える" }).click();
  await page.getByRole("button", { name: "法人営業部長", exact: true }).click();
  const denied = await page.request.post(
    origin + "/api/v1/admin/organization-sync",
    {
      headers: {
        Origin: origin,
        "Content-Type": "application/json",
        "X-Demo-Employee": "manager",
      },
      data: {},
    },
  );
  expect(denied.status()).toBe(403);
  await expect(page.getByRole("button", { name: "権限管理" })).toHaveCount(0);

  const lanDenied = await page.request.post(
    limitedOrigin + "/api/v1/admin/organization-sync",
    {
      headers: {
        Origin: limitedOrigin,
        "Content-Type": "application/json",
        "X-Demo-Employee": "admin",
      },
      data: {},
    },
  );
  expect(lanDenied.status()).toBe(404);
});
