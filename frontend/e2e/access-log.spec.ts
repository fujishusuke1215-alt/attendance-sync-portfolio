import { Buffer } from "node:buffer";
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
  await page.getByLabel("入館履歴CSV").setInputFiles({
    name: "fictional-access.csv",
    mimeType: "text/csv",
    buffer: Buffer.from(sampleCsv, "utf8"),
  });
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
