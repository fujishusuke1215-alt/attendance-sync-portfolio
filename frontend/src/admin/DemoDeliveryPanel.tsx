import { useState } from "react";
import { adminApi } from "./permissionApi";
import { employeeApi, errorCode, post } from "../api";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { useResource } from "../useResource";

type Result = {
  runId: string | null;
  outcome: string;
  waitingForMemberCode: number;
  selected: number;
  submitted: number;
  succeeded: number;
  alreadyRecorded: number;
  retryableFailures: number;
  retryExhausted: number;
  outcomeUnknown: number;
  notSubmitted: number;
};

type Props = {
  employee: Employee;
  resetAccount: () => void;
  permissionsChanged: (selfRevoked: boolean) => void;
};

const batchPath = adminApi + "/demo/attendance-batch";

export function DemoDeliveryPanel({
  employee,
  resetAccount,
  permissionsChanged,
}: Props) {
  const { resource, retry } = useResource<{ latest: Result | null }>(
    batchPath,
    employee,
  );
  const [run, setRun] = useState<Result | null>(null);
  const [notice, setNotice] = useState("");
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  async function seedPast() {
    await perform(async () => {
      const { value } = await employeeApi<{
        outcome: "created" | "already_present" | "pending_identity_required";
        date: string | null;
      }>(adminApi + "/demo/past-check-in", employee, post({}));
      if (value.outcome === "pending_identity_required") {
        setNotice("先に出社QRを新入社員として開き、当日打刻してください。");
      } else {
        setNotice(
          value.outcome === "created"
            ? `架空の前日打刻を追加しました（${value.date}）。`
            : `架空の前日打刻はすでにあります（${value.date}）。`,
        );
      }
    });
  }

  async function synchronize() {
    await perform(async () => {
      const { value } = await employeeApi<{
        outcome: string;
        externalIdentitiesLinked: number;
      }>(adminApi + "/organization-sync", employee, post({}));
      setNotice(
        `架空名簿を反映しました。連携待ちアカウントを${value.externalIdentitiesLinked}件、社員へ紐付けました。`,
      );
    });
  }

  async function sendOnce() {
    await perform(async () => {
      const { value } = await employeeApi<Result>(
        batchPath,
        employee,
        post({}),
      );
      setRun(value);
      setNotice("ローカル模擬ZACへの1回送信が完了しました。");
      retry();
    });
  }

  async function perform(action: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setNotice("");
    setError(undefined);
    try {
      await action();
    } catch (failure: unknown) {
      const code = errorCode(failure);
      setError(code);
      if (code === "access_denied") permissionsChanged(false);
    } finally {
      setBusy(false);
    }
  }

  const latest = resource.kind === "success" ? resource.value.latest : null;
  const result = run ?? latest;
  return (
    <section
      className="permission-content"
      aria-labelledby="demo-delivery-title"
    >
      <h2 id="demo-delivery-title">架空の組織同期と模擬送信</h2>
      <p>
        このワークスペース専用のPostgreSQLスキーマを使います。ZAC送信は同じJavaプロセス内の
        127.0.0.1限定の架空受信先で完結し、実Entra ID・実ZACへは接続しません。
      </p>
      <ol className="demo-flow-steps">
        <li>
          管理者で出社QRを発行し、画面のリンクから新入社員として当日打刻します。
        </li>
        <li>管理者に戻り、前日分を用意してから最初の送信を実行します。</li>
        <li>架空名簿を同期し、保留した履歴を引き継いで再度送信します。</li>
      </ol>
      <div className="permission-actions">
        <button
          className="button button-secondary"
          disabled={busy}
          onClick={() => void seedPast()}
        >
          前日分の架空打刻を用意
        </button>
        <button
          className="button button-secondary"
          disabled={busy}
          onClick={() => void synchronize()}
        >
          架空の月初名簿を同期
        </button>
        <button
          className="button"
          disabled={busy}
          onClick={() => void sendOnce()}
        >
          {busy ? "処理しています" : "模擬送信を1回実行"}
        </button>
      </div>
      {resource.kind === "loading" && (
        <p role="status">送信履歴を確認しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      {notice && (
        <p className="notice notice-success" role="status">
          {notice}
        </p>
      )}
      {result && <BatchResult result={result} />}
      {error && (
        <Failure code={error} retry={retry} resetAccount={resetAccount} />
      )}
    </section>
  );
}

function BatchResult({ result }: { result: Result }) {
  return (
    <div className="notice" role="status" aria-label="模擬送信結果">
      <strong>送信結果: {result.outcome}</strong>
      <ul>
        <li>社員コード未確定で保留: {result.waitingForMemberCode}件</li>
        <li>送信対象: {result.selected}件</li>
        <li>要求に含めた行: {result.submitted}件</li>
        <li>受理: {result.succeeded}件</li>
        <li>ZAC側に既存: {result.alreadyRecorded}件</li>
        <li>
          再試行可能 / 上限停止: {result.retryableFailures} /{" "}
          {result.retryExhausted}件
        </li>
        <li>
          結果不確定 / 未送信: {result.outcomeUnknown} / {result.notSubmitted}件
        </li>
      </ul>
      {result.submitted === 0 && result.waitingForMemberCode > 0 && (
        <p>社員コード未確定の行は要求に含めず、送信試行を記録しません。</p>
      )}
    </div>
  );
}
