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
  viewNewHireHistory?: () => void;
};

const batchPath = adminApi + "/demo/attendance-batch";

type PendingAction = "past" | "sync" | "delivery";
type Notice = { text: string; next?: "check-hold" | "submit" };

function nextAction(
  notice: Notice | undefined,
  result: Result | null,
): { action?: PendingAction; hint: string } {
  if (notice?.next === "check-hold")
    return {
      action: "delivery",
      hint: "名簿を同期する前に、模擬送信で打刻が保留になることを確かめます。",
    };
  if (notice?.next === "submit")
    return {
      action: "delivery",
      hint: "模擬送信を実行し、同期前に保留された打刻が受理されるか確認します。",
    };
  if (notice) return { hint: "今日の打刻と名簿の連携状況を確認してください。" };
  if (!result)
    return {
      action: "past",
      hint: "新入社員として今日の出社を記録したら、比較用に前日の打刻を追加します。",
    };
  if (inProgress(result))
    return { hint: "処理が終わったら最新の送信結果を確認してください。" };
  if (
    result.outcome !== "completed" ||
    result.outcomeUnknown ||
    result.retryExhausted ||
    result.retryableFailures
  )
    return {
      hint: "結果の内訳を確認してください。結果が不確定な行は自動で再送されません。",
    };
  if (result.waitingForMemberCode > 0)
    return {
      action: "sync",
      hint: "前回は社員コードが未確定でした。名簿を同期してから、もう一度模擬送信を実行します。",
    };
  if (result.submitted > 0)
    return {
      action: "delivery",
      hint: "もう一度模擬送信し、送信済みの打刻が追加で送られないことを確かめます。",
    };
  return {
    hint: "新入社員の月別履歴で最初の打刻時刻を確認できます。月初の前日分は前月にあります。",
  };
}

export function DemoDeliveryPanel({
  employee,
  resetAccount,
  onAccessDenied,
  viewNewHireHistory,
}: Props) {
  const { resource, retry } = useResource<{ latest: Result | null }>(
    batchPath,
    employee,
    onAccessDenied,
  );
  // A lost POST invalidates the last GET until we explicitly read the latest run.
  const [run, setRun] = useState<Result | "unconfirmed">();
  const [notice, setNotice] = useState<Notice>();
  const [error, setError] = useState<string>();
  const [working, setWorking] = useState<PendingAction>();
  const busy = working !== undefined;

  async function seedPast() {
    await perform("past", async () => {
      const { value } = await employeeApi<{
        outcome:
          | "created"
          | "already_present"
          | "pending_identity_required"
          | "check_in_required";
        date: string | null;
      }>(adminApi + "/demo/past-check-in", employee, post({}));
      if (value.outcome === "pending_identity_required") {
        setNotice({
          text: "前日分を追加できるのは、新入社員が出社QRを開いてから名簿に連携されるまでです。",
        });
      } else if (value.outcome === "check_in_required") {
        setNotice({
          text: "先に新入社員として出社QRを開き、今日の打刻を行ってください。",
        });
      } else {
        setNotice({
          text:
            value.outcome === "created"
              ? `架空の前日打刻を追加しました（${value.date}）。`
              : `架空の前日打刻はすでにあります（${value.date}）。`,
          next: "check-hold",
        });
      }
    });
  }

  async function synchronize() {
    await perform("sync", async () => {
      const { value } = await employeeApi<{
        outcome: string;
        externalIdentitiesLinked: number;
      }>(adminApi + "/organization-sync", employee, post({}));
      setNotice({
        text: `架空名簿を反映しました。連携待ちアカウントを${value.externalIdentitiesLinked}件、社員へ紐付けました。`,
        next: "submit",
      });
    });
  }

  async function sendOnce() {
    await perform("delivery", async () => {
      const { value } = await employeeApi<Result>(
        batchPath,
        employee,
        post({}),
      );
      setRun(value);
    });
  }

  async function perform(
    operation: PendingAction,
    action: () => Promise<void>,
  ) {
    if (busy) return;
    setWorking(operation);
    setNotice(undefined);
    setError(undefined);
    try {
      await action();
    } catch (failure: unknown) {
      const code = errorCode(failure);
      if (operation === "delivery") setRun("unconfirmed");
      setError(isWriteUnconfirmed(code) ? operation + "_unconfirmed" : code);
      if (code === "access_denied") onAccessDenied();
    } finally {
      setWorking(undefined);
    }
  }

  const latest = resource.kind === "success" ? resource.value.latest : null;
  const unconfirmed = run === "unconfirmed";
  const result = unconfirmed ? null : (run ?? latest);
  const guide =
    !unconfirmed && !error && (result || resource.kind === "success")
      ? nextAction(notice, result)
      : null;
  const actionStyle = (action: PendingAction) =>
    action === guide?.action ? "button" : "button button-secondary";
  function refreshLatest() {
    setNotice(undefined);
    setRun(undefined);
    setError(undefined);
    retry();
  }
  return (
    <section
      className="permission-content delivery"
      aria-labelledby="demo-delivery-title"
    >
      <header className="delivery-header">
        <h1 id="demo-delivery-title">組織同期・模擬送信</h1>
        <p>名簿の同期前と同期後で送信結果を比べます。送信先はデモ専用です。</p>
      </header>
      <div className="card delivery-controls">
        {guide && (
          <div className="delivery-hint" aria-live="polite">
            <strong>操作ガイド</strong>
            <p>{guide.hint}</p>
          </div>
        )}
        <div className="delivery-actions">
          <button
            className={actionStyle("past")}
            disabled={busy}
            onClick={() => void seedPast()}
          >
            {working === "past" ? "前日分を準備中…" : "前日分の架空打刻を用意"}
          </button>
          <button
            className={actionStyle("delivery")}
            disabled={busy}
            onClick={() => void sendOnce()}
          >
            {working === "delivery" ? "送信中…" : "模擬送信を1回実行"}
          </button>
          <button
            className={actionStyle("sync")}
            disabled={busy}
            onClick={() => void synchronize()}
          >
            {working === "sync" ? "名簿を同期中…" : "架空の月初名簿を同期"}
          </button>
        </div>
        {notice && (
          <p
            className={
              notice.next ? "notice notice-success" : "notice notice-quiet"
            }
            role="status"
          >
            {notice.text}
          </p>
        )}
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
      {result && (
        <BatchResult result={result} beforeSync={notice?.next === "submit"} />
      )}
      {!result && !unconfirmed && resource.kind === "success" && (
        <p className="delivery-empty">
          まだ模擬送信を実行していません。実行後に保留・送信試行・受理の件数がここに表示されます。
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
      {result &&
        result.outcome === "completed" &&
        result.waitingForMemberCode === 0 &&
        !error && (
          <button
            className={
              result.submitted > 0
                ? "text-button delivery-return"
                : "button delivery-return"
            }
            disabled={busy || !viewNewHireHistory}
            onClick={viewNewHireHistory}
          >
            新入社員に切り替えて履歴を見る
          </button>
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
      if (result.waitingForMemberCode > 0)
        return "社員コードが未確定の打刻を保留しました";
      return "追加で送信する打刻はありません";
    default:
      return "送信結果を確認してください";
  }
}

function BatchResult({
  result,
  beforeSync,
}: {
  result: Result;
  beforeSync: boolean;
}) {
  const attention = result.outcome !== "completed" && !inProgress(result);
  return (
    <section
      className="card delivery-result"
      role="status"
      aria-label="模擬送信結果"
    >
      <h2>{beforeSync ? "名簿同期前の送信結果" : "直近の送信結果"}</h2>
      <p
        className={attention ? "result-title result-attention" : "result-title"}
      >
        {resultLabel(result)}
      </p>
      {inProgress(result) ? (
        <p>実行結果が確定してから件数を表示します。</p>
      ) : (
        <>
          <ul className="delivery-counts">
            <li>
              社員コード未確定で保留:{" "}
              <strong>{result.waitingForMemberCode}件</strong>
            </li>
            <li>
              送信試行: <strong>{result.submitted}件</strong>
            </li>
            <li>
              受理: <strong>{result.succeeded}件</strong>
            </li>
          </ul>
          <p className="delivery-note">
            {result.submitted === 0 && result.waitingForMemberCode > 0
              ? "保留した打刻は送信していません。再試行の回数も増えません。"
              : "送信試行は、今回の要求に含めた打刻の件数です。過去の試行は含みません。"}
          </p>
          <ul className="delivery-breakdown">
            <li>送信対象: {result.selected}件</li>
            <li>要求に含めた行: {result.submitted}件</li>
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
        </>
      )}
    </section>
  );
}
