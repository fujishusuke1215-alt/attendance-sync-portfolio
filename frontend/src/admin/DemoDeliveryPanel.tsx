import { useEffect, useRef, useState } from "react";
import { adminApi } from "./permissionApi";
import { employeeApi, errorCode, isWriteUnconfirmed, post } from "../api";
import { Icon } from "../Icon";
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
      hint: "名簿を取り込む前に「打刻を送る」を押してみましょう。社員番号が分からない打刻は保留になります。",
    };
  if (notice?.next === "submit")
    return {
      action: "delivery",
      hint: "「打刻を送る」を押して、名簿に載る前の打刻も届くか確認しましょう。",
    };
  if (notice)
    return {
      hint: "「社員を切り替える」から、新入社員の打刻履歴を確認できます。",
    };
  if (!result)
    return {
      action: "past",
      hint: "新入社員として打刻したら、前日分も追加しましょう。2日分をまとめて送る体験ができます。",
    };
  if (inProgress(result))
    return {
      hint: "送信中です。少し待ってから「最新の送信結果を確認」を押してください。",
    };
  if (
    result.outcome !== "completed" ||
    result.outcomeUnknown ||
    result.retryExhausted ||
    result.retryableFailures
  )
    return {
      hint: "送信結果の内訳を確認してください。ZACに届いたか分からない打刻は、重複を防ぐため自動で送り直しません。",
    };
  if (result.waitingForMemberCode > 0)
    return {
      action: "sync",
      hint: "「社員名簿を取り込む」を押して、新入社員の打刻と社員番号を結び付けましょう。",
    };
  if (result.submitted > 0)
    return {
      action: "delivery",
      hint: "もう一度「打刻を送る」を押すと、同じ打刻は二重に送られないことを確認できます。",
    };
  return {
    hint: "新入社員の履歴で、記録した時刻を確認できます。月をまたいだ場合は前の月もご覧ください。",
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
  const feedback = useRef<HTMLDivElement>(null);

  // Keep the outcome visible on small screens without moving focus off the control.
  useEffect(() => {
    if (!busy && (run || notice || error)) {
      feedback.current?.scrollIntoView({ block: "nearest" });
    }
  }, [busy, run, notice, error]);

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
          text: "前日分を追加できるのは、新入社員の打刻後、社員名簿と照合する前だけです。最初から試すには、下の「デモの保存期間とリセット」を開いてください。",
        });
      } else if (value.outcome === "check_in_required") {
        setNotice({
          text: "「社員を切り替える」に戻り、「新入社員として打刻を試す」を押してください。",
        });
      } else {
        setNotice({
          text:
            value.outcome === "created"
              ? `前日の打刻を追加しました（${value.date}）。`
              : `前日の打刻はすでにあります（${value.date}）。`,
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
        text: `社員名簿を取り込みました。新たに社員番号と照合できたのは${value.externalIdentitiesLinked}人です。`,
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
  const historyLink = result &&
    result.outcome === "completed" &&
    result.waitingForMemberCode === 0 &&
    !error && (
      <button
        className={result.submitted > 0 ? "text-button" : "button"}
        disabled={busy || !viewNewHireHistory}
        onClick={viewNewHireHistory}
      >
        新入社員に切り替えて履歴を見る
      </button>
    );
  const showPreparation = !result && !notice?.next && guide !== null;
  const pastCheckIn = (
    <button
      className={actionStyle("past")}
      disabled={busy}
      onClick={() => void seedPast()}
    >
      {working === "past" ? "追加中…" : "前日の打刻を追加"}
    </button>
  );
  return (
    <section
      className="permission-content delivery"
      aria-labelledby="demo-delivery-title"
    >
      <header className="delivery-header">
        <h1 id="demo-delivery-title">社員名簿の取り込みと打刻の送信</h1>
        <p>
          会社の基幹システム「ZAC」に打刻を送るには、名簿上の社員番号が必要です。
        </p>
      </header>

      <div className="delivery-controls">
        <div className="delivery-feedback" ref={feedback}>
          {resource.kind === "loading" && (
            <p role="status">前回の送信結果を確認しています。</p>
          )}
          {resource.kind === "error" && !run && !unconfirmed && (
            <Failure
              code={resource.code}
              retry={retry}
              resetAccount={resetAccount}
            />
          )}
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

          {result && (
            <BatchResult
              result={result}
              beforeSync={notice?.next === "submit"}
            />
          )}
          {error && <Failure code={error} resetAccount={resetAccount} />}
          {(unconfirmed || (result && inProgress(result))) && (
            <div className="notice">
              <p>
                別のタブで操作した分も含め、最後に送ったときの結果を確認できます。
              </p>
              <button
                className="button button-secondary"
                disabled={busy}
                onClick={refreshLatest}
              >
                最新の送信結果を確認
              </button>
            </div>
          )}
          {guide && (
            <div className="delivery-hint" aria-live="polite">
              <div>
                <strong>
                  {guide.action === "past"
                    ? "新入社員の打刻で試す"
                    : "次の操作"}
                </strong>
                <p>{guide.hint}</p>
              </div>
              {showPreparation && pastCheckIn}
              {!guide.action && historyLink}
            </div>
          )}
        </div>
        <div className="delivery-actions">
          <section className="card transfer" aria-labelledby="roster-title">
            <div className="direction">
              <Icon name="download" /> ZAC<span className="sr-only">から</span>
              <Icon name="arrow" />
              出社ノート<span className="sr-only">へ</span>
            </div>
            <h2 id="roster-title">社員名簿の取り込み</h2>
            <p>
              月初に社員と部署の情報を取り込みます。入社初日の打刻も、本人の履歴に引き継ぎます。
            </p>
            <button
              className={actionStyle("sync")}
              disabled={busy}
              onClick={() => void synchronize()}
            >
              {working === "sync" ? "取り込み中…" : "社員名簿を取り込む"}
            </button>
          </section>
          <section className="card transfer" aria-labelledby="send-title">
            <div className="direction">
              <Icon name="send" /> 出社ノート
              <span className="sr-only">から</span>
              <Icon name="arrow" />
              ZAC<span className="sr-only">へ</span>
            </div>
            <h2 id="send-title">出社打刻の送信</h2>
            <p>
              社員番号と打刻日時を送ります。保留していた打刻も、元の日時でまとめて送れます。
            </p>
            <button
              className={actionStyle("delivery")}
              disabled={busy}
              onClick={() => void sendOnce()}
            >
              {working === "delivery" ? "送信中…" : "打刻を送る"}
            </button>
          </section>
        </div>
        <p className="demo-disclaimer">
          <Icon name="info" />
          デモでは架空の名簿と送信先を使います。実際のZACには接続しません。
        </p>
      </div>
      {guide?.action && historyLink}
      {!showPreparation && (
        <details className="delivery-preparation">
          <summary>デモ用の打刻を追加するには</summary>
          <p>
            新入社員が今日の打刻を済ませ、社員番号がまだ分からない間だけ、前日の打刻を1件追加できます。
          </p>
          {pastCheckIn}
        </details>
      )}
      {!result && !unconfirmed && resource.kind === "success" && (
        <p className="delivery-empty">
          まだ打刻を送っていません。送信後は、送った件数と保留の件数を確認できます。
        </p>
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
      return "打刻を送信中です";
    case "outcome_unknown":
      return "ZACに届いたか確認できない打刻があります";
    case "completed_with_errors":
      return "送信できなかった打刻があります";
    case "completed":
      if (result.submitted > 0) return "打刻を送りました";
      if (result.waitingForMemberCode > 0)
        return "社員番号が分かるまで、打刻の送信を保留します";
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
      className={
        beforeSync ? "card delivery-result previous" : "card delivery-result"
      }
      role="status"
      aria-label="打刻の送信結果"
    >
      <h2>{beforeSync ? "名簿を取り込む前の送信結果" : "直近の送信結果"}</h2>
      <p
        className={
          attention
            ? "result-title result-attention"
            : result.waitingForMemberCode > 0 && result.submitted === 0
              ? "result-title result-hold"
              : "result-title"
        }
      >
        {beforeSync &&
        result.waitingForMemberCode > 0 &&
        result.submitted === 0 &&
        result.outcome === "completed"
          ? "社員番号が分からなかったため、送信を保留しました"
          : resultLabel(result)}
      </p>
      {inProgress(result) ? (
        <p>処理が終わると件数を確認できます。</p>
      ) : (
        <>
          <ul className="delivery-counts">
            <li>
              保留 <strong>{result.waitingForMemberCode}件</strong>
            </li>
            <li>
              送信 <strong>{result.submitted}件</strong>
            </li>
            <li>
              受け付け済み <strong>{result.succeeded}件</strong>
            </li>
          </ul>
          <p className="delivery-note">
            {result.submitted === 0 && result.waitingForMemberCode > 0
              ? "保留中の打刻は送っていません。送信の失敗にも数えません。"
              : "今回送った打刻のうち、新たに登録できた件数を「受け付け済み」に表示しています。"}
          </p>
          <details className="delivery-breakdown">
            <summary>送信結果の内訳</summary>
            <ul>
              <li>送信対象 {result.selected}件</li>
              <li>実際に送った打刻 {result.submitted}件</li>
              <li>送信先に記録済み {result.alreadyRecorded}件</li>
              <li>再送できる打刻 {result.retryableFailures}件</li>
              <li>失敗が続き再送停止 {result.retryExhausted}件</li>
              <li>受け付けたか不明 {result.outcomeUnknown}件</li>
              <li>送信できなかった打刻 {result.notSubmitted}件</li>
            </ul>
          </details>
        </>
      )}
    </section>
  );
}
