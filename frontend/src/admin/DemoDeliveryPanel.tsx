import { useState } from "react";
import { adminApi } from "./permissionApi";
import { employeeApi, errorCode, isWriteUnconfirmed, post } from "../api";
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
  onAccessDenied: () => void;
};

const batchPath = adminApi + "/demo/attendance-batch";

export function DemoDeliveryPanel({
  employee,
  resetAccount,
  onAccessDenied,
}: Props) {
  const { resource, retry } = useResource<{ latest: Result | null }>(
    batchPath,
    employee,
    onAccessDenied,
  );
  // A lost POST invalidates the last GET until we explicitly read the latest run.
  const [run, setRun] = useState<Result | "unconfirmed">();
  const [notice, setNotice] = useState("");
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  async function seedPast() {
    await perform("past_unconfirmed", async () => {
      const { value } = await employeeApi<{
        outcome:
          | "created"
          | "already_present"
          | "pending_identity_required"
          | "check_in_required";
        date: string | null;
      }>(adminApi + "/demo/past-check-in", employee, post({}));
      if (value.outcome === "pending_identity_required") {
        setNotice(
          "前日分を追加できるのは、新入社員が出社QRを開いてから名簿に連携されるまでです。",
        );
      } else if (value.outcome === "check_in_required") {
        setNotice(
          "先に新入社員として出社QRを開き、今日の打刻を行ってください。",
        );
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
    await perform("sync_unconfirmed", async () => {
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
    await perform("delivery_unconfirmed", async () => {
      const { value } = await employeeApi<Result>(
        batchPath,
        employee,
        post({}),
      );
      setRun(value);
    });
  }

  async function perform(
    unconfirmedCode:
      "past_unconfirmed" | "sync_unconfirmed" | "delivery_unconfirmed",
    action: () => Promise<void>,
  ) {
    if (busy) return;
    setBusy(true);
    setNotice("");
    setError(undefined);
    try {
      await action();
    } catch (failure: unknown) {
      const code = errorCode(failure);
      if (unconfirmedCode === "delivery_unconfirmed") setRun("unconfirmed");
      setError(isWriteUnconfirmed(code) ? unconfirmedCode : code);
      if (code === "access_denied") onAccessDenied();
    } finally {
      setBusy(false);
    }
  }

  const latest = resource.kind === "success" ? resource.value.latest : null;
  const unconfirmed = run === "unconfirmed";
  const result = unconfirmed ? null : (run ?? latest);
  function refreshLatest() {
    setRun(undefined);
    setError(undefined);
    retry();
  }
  return (
    <section
      className="permission-content"
      aria-labelledby="demo-delivery-title"
    >
      <h1 id="demo-delivery-title">組織同期・模擬送信</h1>
      <p>
        新入社員の打刻は社員コードが決まるまで保留されます。名簿を同期したら、前日と今日の打刻をまとめて送ってみましょう。送信先はこのブラウザーデモ専用です。
      </p>
      <ol className="demo-flow-steps">
        <li>
          入口の「新入社員として出社を記録」から本人確認し、現在有効なQRで当日打刻します。
        </li>
        <li>
          管理者に切り替え、前日分を用意してから同期前の送信を実行します。社員コード未確定の2件は保留され、送信試行は0件です。
        </li>
        <li>
          架空名簿を同期し、保留した履歴を引き継いで送信します。もう一度実行しても追加送信はありません。
        </li>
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
      {resource.kind === "error" && !run && !unconfirmed && (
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
      {!result && !unconfirmed && resource.kind === "success" && (
        <p>
          まだ模擬送信を実行していません。新入社員の当日打刻と前日分を用意し、名簿を同期する前に実行すると、送信0件・保留2件・送信試行0件を確認できます。
        </p>
      )}
      {error && <Failure code={error} resetAccount={resetAccount} />}
      {(unconfirmed || (result && inProgress(result))) && (
        <div className="notice">
          <p>別のタブでの実行も含め、保存済みの最新1回を表示します。</p>
          <button
            className="button button-secondary"
            disabled={busy}
            onClick={refreshLatest}
          >
            最新の送信結果を確認
          </button>
        </div>
      )}
    </section>
  );
}

function inProgress(result: Result) {
  return result.outcome === "already_running" || result.outcome === "running";
}

function resultLabel(result: Result) {
  switch (result.outcome) {
    case "already_running":
      return "別の送信処理が進行中です";
    case "running":
      return "模擬送信を実行中です";
    case "outcome_unknown":
      return "受け取りを確認できない打刻があります";
    case "completed_with_errors":
      return "送信できなかった打刻があります";
    case "completed":
      if (result.submitted > 0) return "模擬送信が完了しました";
      if (result.waitingForMemberCode > 0) return "名簿との連携を待っています";
      return "追加で送信する打刻はありません";
    default:
      return "送信結果を確認してください";
  }
}

function BatchResult({ result }: { result: Result }) {
  return (
    <div className="notice" role="status" aria-label="模擬送信結果">
      <strong>{resultLabel(result)}</strong>
      {inProgress(result) ? (
        <p>実行結果が確定してから件数を表示します。</p>
      ) : (
        <>
          <p>
            今回の送信試行は要求に含めた打刻の件数です。累計の再試行回数は含みません。
          </p>
          <ul>
            <li>社員コード未確定で保留: {result.waitingForMemberCode}件</li>
            <li>送信対象: {result.selected}件</li>
            <li>要求に含めた行: {result.submitted}件</li>
            <li>送信試行: {result.submitted}件</li>
            <li>受理: {result.succeeded}件</li>
            <li>ZAC側に既存: {result.alreadyRecorded}件</li>
            <li>
              再試行可能 / 上限停止: {result.retryableFailures} /{" "}
              {result.retryExhausted}件
            </li>
            <li>
              結果不確定 / 未送信: {result.outcomeUnknown} /{" "}
              {result.notSubmitted}件
            </li>
          </ul>
          {result.submitted === 0 && result.waitingForMemberCode > 0 && (
            <p>社員コード未確定の行は要求に含めず、送信試行を記録しません。</p>
          )}
        </>
      )}
    </div>
  );
}
