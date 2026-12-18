import {
  expect,
  normalLink,
  origin,
  queryDisposableSql,
  qrLink,
  runDisposableSql,
  runOneShotBatch,
  test,
} from "./support";

test.use({
  viewport: { width: 1440, height: 1000 },
  isMobile: false,
  hasTouch: false,
});

test.skip(
  process.env.ATTENDANCE_TEST_PC_DEMO !== "true",
  "Run npm run demo:pc for the local mock ZAC flow.",
);

test("PC-only demo keeps a pending punch, syncs it, sends once, and does not resend", async ({
  page,
  browser,
}) => {
  test.setTimeout(120000);

  await page.goto(normalLink);
  await page.getByRole("button", { name: "管理者", exact: true }).click();
  await page.getByRole("button", { name: "出社打刻用QR", exact: true }).click();
  await page.getByRole("button", { name: "QRを初回発行" }).click();
  await expect(
    page.getByRole("img", { name: "掲示用の出社打刻QR" }),
  ).toBeVisible();

  const qrResponse = await page.request.get(
    origin + "/api/v1/admin/attendance-qr",
    {
      headers: { "X-Demo-Employee": "admin" },
    },
  );
  expect(qrResponse.status()).toBe(200);
  const { current } = (await qrResponse.json()) as {
    current: { url: string };
  };
  expect(new URL(current.url).pathname).toBe("/qr-check-in");
  const qrToken = new URLSearchParams(new URL(current.url).hash.slice(1)).get(
    "qr",
  );
  expect(qrToken).toBeTruthy();

  const employeeContext = await browser.newContext({
    viewport: { width: 1440, height: 1000 },
  });
  try {
    const employee = await employeeContext.newPage();
    // Open the posted QR destination in a fresh desktop context instead of scanning it.
    await employee.goto(qrLink(qrToken!));
    await employee
      .getByRole("button", { name: "架空の新入社員", exact: true })
      .click();
    await expect(employee.locator(".notice-success")).toContainText(
      "出社を記録しました",
    );
    await expect(
      employee.getByText(/社員名簿との照合が済むまでは/),
    ).toBeVisible();
    const todayPunch = await employee
      .locator(".notice-success time")
      .getAttribute("datetime");
    expect(todayPunch).toBeTruthy();

    await employee
      .getByRole("button", { name: "月別履歴", exact: true })
      .click();
    await expect(employee.locator(".records time").first()).toHaveAttribute(
      "datetime",
      todayPunch!,
    );

    // This fixed fictional row makes the batch demo independent of the month or weekday.
    runDisposableSql(`
    INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)
    SELECT id, DATE '2024-01-08', TIMESTAMPTZ '2024-01-08 09:00:00+09:00'
    FROM employee_external_identities
    WHERE tenant_id = '10000000-0000-4000-8000-000000000001'
      AND object_id = '20000000-0000-4000-8000-000000000011'
      AND state = 'pending'
    ON CONFLICT (employee_id, attendance_date) DO NOTHING;
  `);
    expect(
      queryDisposableSql(
        "SELECT count(*)::text FROM attendance_check_ins WHERE attendance_date = DATE '2024-01-08'",
      ),
    ).toBe("1");

    const beforeSync = runOneShotBatch();
    expect(beforeSync).toContain(
      "waitingForMemberCode=2 selected=0 submitted=0 succeeded=0",
    );
    expect(
      queryDisposableSql(
        "SELECT count(*)::text || '|' || COALESCE(sum(attempt_count), 0)::text FROM zac_attendance_sync_state",
      ),
    ).toBe("0|0");
    console.log(
      "Confirmed before sync: two rows waiting, zero selected or attempted.",
    );

    await page.getByRole("button", { name: "権限管理", exact: true }).click();
    await page
      .getByRole("button", { name: "社員名簿の取り込み", exact: true })
      .click();
    await page
      .getByRole("button", { name: "社員名簿を取り込む", exact: true })
      .click();
    await expect(
      page.getByRole("status", { name: "社員名簿の取り込み結果" }),
    ).toContainText("社員番号と結び付けたアカウント: 1件");

    await employee.reload();
    await expect(
      employee.getByText(/社員名簿との照合が済むまでは/),
    ).toHaveCount(0);
    await employee
      .getByRole("button", { name: "月別履歴", exact: true })
      .click();
    await expect(employee.locator(".records time").first()).toHaveAttribute(
      "datetime",
      todayPunch!,
    );

    const afterSync = runOneShotBatch();
    expect(afterSync).toContain(
      "waitingForMemberCode=0 selected=2 submitted=2 succeeded=2",
    );
    expect(
      queryDisposableSql(
        "SELECT count(*)::text || '|' || COALESCE(sum(attempt_count), 0)::text FROM zac_attendance_sync_state",
      ),
    ).toBe("2|2");
    console.log(
      "Confirmed after sync: one request sent both rows as DEMO-011.",
    );

    const repeated = runOneShotBatch();
    expect(repeated).toContain("selected=0 submitted=0 succeeded=0");
    expect(
      queryDisposableSql(
        "SELECT count(*)::text || '|' || COALESCE(sum(attempt_count), 0)::text FROM zac_attendance_sync_state",
      ),
    ).toBe("2|2");
    console.log("Confirmed rerun: no rows or attempts were added.");
  } finally {
    await employeeContext.close();
  }
});
