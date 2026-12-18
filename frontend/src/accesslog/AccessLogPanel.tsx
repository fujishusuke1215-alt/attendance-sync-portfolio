import {
  useDeferredValue,
  useMemo,
  useRef,
  useState,
  type FormEvent,
} from "react";
import { dateLabel, timeLabel } from "../calendar";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import type { ReconciliationStatus } from "./accessLogApi";
import { useAccessLogs } from "./useAccessLogs";

const statusLabels: Record<ReconciliationStatus, string> = {
  check_in_without_entry: "打刻あり・入館記録なし",
  entry_without_check_in: "入館記録あり・打刻なし",
  check_in_before_entry: "打刻が初回入館より1分以上早い",
  consistent: "一致",
};
const statusOrder: ReconciliationStatus[] = [
  "check_in_without_entry",
  "entry_without_check_in",
  "check_in_before_entry",
  "consistent",
];
type Filter = "mismatch" | "all" | ReconciliationStatus;

function formatTimestamp(value: string | null) {
  return value ? timeLabel(value) : "―";
}

function formatImportedAt(value: string) {
  return new Intl.DateTimeFormat("ja-JP", {
    dateStyle: "medium",
    timeStyle: "short",
    timeZone: "Asia/Tokyo",
  }).format(new Date(value));
}

export function AccessLogPanel({
  employee,
  canView,
  canImport,
  resetAccount,
  onAccessDenied,
  publicDemo = false,
}: {
  employee: Employee;
  canView: boolean;
  canImport: boolean;
  resetAccount: () => void;
  onAccessDenied: () => void;
  publicDemo?: boolean;
}) {
  const {
    range,
    editRange,
    submitRange,
    comparison,
    history,
    refreshHistory,
    upload,
    importCsv,
    clearUpload,
    download,
    downloadFictionalCsv,
  } = useAccessLogs(employee, canView, canImport, onAccessDenied);
  const result = comparison?.kind === "success" ? comparison.value : null;
  const isReconciling = comparison?.kind === "loading";
  const isUploading = upload?.kind === "loading";
  const [file, setFile] = useState<File | null>(null);
  const [filter, setFilter] = useState<Filter>("mismatch");
  const [nameQuery, setNameQuery] = useState("");
  const fileInput = useRef<HTMLInputElement>(null);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!file) return;
    const clearSelection = await importCsv(file);
    if (clearSelection) {
      setFile(null);
      if (fileInput.current) fileInput.current.value = "";
    }
  }

  const deferredNameQuery = useDeferredValue(nameQuery.trim());
  const rows = useMemo(() => {
    if (!result) return [];
    return result.rows.filter((row) => {
      if (filter === "mismatch" && row.status === "consistent") return false;
      if (filter !== "mismatch" && filter !== "all" && row.status !== filter)
        return false;
      return (
        !deferredNameQuery ||
        row.displayName.includes(deferredNameQuery) ||
        row.departments.some((department) =>
          department.includes(deferredNameQuery),
        )
      );
    });
  }, [result, filter, deferredNameQuery]);
  const counts = useMemo(() => {
    const value: Record<ReconciliationStatus, number> = {
      check_in_without_entry: 0,
      entry_without_check_in: 0,
      check_in_before_entry: 0,
      consistent: 0,
    };
    result?.rows.forEach((row) => value[row.status]++);
    return value;
  }, [result]);

  return (
    <section
      className="card team-card access-log-panel"
      aria-labelledby="access-log-title"
    >
      <h1 id="access-log-title">入館照合</h1>
      <p>
        担当部署の社員ごとに、出社の打刻とその日最初に入館した時刻を比べます。片方だけ記録がある日や、入館より1分以上早く打刻した日が分かります。
      </p>

      {canImport && (
        <>
          <form
            className="access-log-upload"
            onSubmit={(event) => void submit(event)}
          >
            <h2>入館記録を取り込む</h2>
            <p>
              1〜10日、11〜20日、21日〜月末のいずれかの期間のCSVを使います。同じ期間の再取り込みで、前の記録を置き換えます。
            </p>
            <p className="field-help">
              UTF-8またはShift_JISのCSV（20
              MiBまで）を選んでください。ファイル自体やカード番号は保存しません。架空のデータだけを使用してください。
            </p>
            {publicDemo && (
              <button
                className="button button-secondary"
                type="button"
                disabled={download?.kind === "loading"}
                onClick={downloadFictionalCsv}
              >
                架空の入館CSVをダウンロード
              </button>
            )}
            {download?.kind === "error" && <Failure code={download.code} />}
            <label>
              CSVファイル
              <input
                ref={fileInput}
                type="file"
                accept=".csv,text/csv"
                aria-label="入館履歴CSV"
                disabled={isUploading}
                onChange={(event) => {
                  clearUpload();
                  setFile(event.target.files?.[0] ?? null);
                }}
              />
            </label>
            <button
              className="button"
              type="submit"
              disabled={!file || isUploading}
            >
              {isUploading ? "取り込み中…" : "CSVを取り込む"}
            </button>
            {file && (
              <p role="status">
                選択中: {file.name}（{Math.ceil(file.size / 1024)} KiB）
              </p>
            )}
            {upload?.kind === "error" && <Failure code={upload.code} />}
            {upload?.kind === "success" && (
              <p role="status">
                {upload.value.periodStart} ～ {upload.value.periodEnd}{" "}
                のCSVを取り込みました。
              </p>
            )}
          </form>

          <section
            className="access-log-history"
            aria-labelledby="access-log-history-title"
          >
            <h2 id="access-log-history-title">取込履歴</h2>
            {upload?.kind === "error" &&
              upload.code === "import_unconfirmed" &&
              history.kind === "success" && (
                <button
                  type="button"
                  className="button button-secondary"
                  onClick={refreshHistory}
                >
                  取込履歴を更新
                </button>
              )}
            {history.kind === "error" ? (
              <Failure
                code={history.code}
                retry={refreshHistory}
                resetAccount={resetAccount}
              />
            ) : history.kind === "loading" ? (
              <p role="status">取込履歴を読み込んでいます。</p>
            ) : history.value.length ? (
              <div
                className="access-log-history-list"
                role="list"
                aria-label="入館CSVの取込履歴"
              >
                {history.value.map((item) => (
                  <article
                    className="access-log-history-item"
                    role="listitem"
                    key={item.id}
                  >
                    <strong>
                      {item.periodStart} ～ {item.periodEnd}
                    </strong>
                    <span>
                      {item.status === "active" ? "有効" : "置き換え済み"}
                    </span>
                    <span>
                      取込: {item.sourceRowCount}行・照合用記録:{" "}
                      {item.importedEntryCount}件
                    </span>
                    <span>
                      未解決カード: {item.unresolvedCardCount}
                      枚・読み取りエラー: {item.parseErrorCount}行
                    </span>
                    <span>
                      {item.uploadedByName} ·{" "}
                      {formatImportedAt(item.uploadedAt)}（日本時間）
                    </span>
                  </article>
                ))}
              </div>
            ) : (
              <p className="empty-history">
                まだ入館CSVの取込履歴はありません。
              </p>
            )}
          </section>
        </>
      )}

      {!canView ? (
        <p className="notice" role="status">
          照合結果を閲覧するには、担当部署の閲覧権限が必要です。管理者権限だけでは閲覧できません。
        </p>
      ) : (
        <section
          className="access-log-results"
          aria-labelledby="access-log-results-title"
        >
          <h2 id="access-log-results-title">打刻と入館記録を比べる</h2>
          <p className="field-help">
            開始日と終了日を含む62日以内で指定してください。入館記録を取り込んだ期間のうち、土日と登録済みの休日を除いて照合します。
          </p>
          <form
            className="team-date-controls"
            onSubmit={(event) => {
              event.preventDefault();
              submitRange();
            }}
          >
            <label>
              開始日
              <input
                aria-label="照合開始日"
                type="date"
                disabled={isUploading}
                value={range.from}
                onChange={(event) =>
                  editRange({ ...range, from: event.target.value })
                }
              />
            </label>
            <label>
              終了日
              <input
                aria-label="照合終了日"
                type="date"
                disabled={isUploading}
                value={range.to}
                onChange={(event) =>
                  editRange({ ...range, to: event.target.value })
                }
              />
            </label>
            <button
              className="button button-secondary"
              type="submit"
              disabled={isReconciling || isUploading}
            >
              {isReconciling ? "照合中…" : "照合する"}
            </button>
          </form>
          {comparison?.kind === "invalid" && (
            <p className="notice notice-error" role="alert">
              {comparison.message}
            </p>
          )}
          {comparison?.kind === "error" && (
            <Failure
              code={comparison.code}
              retry={isUploading ? undefined : submitRange}
              resetAccount={resetAccount}
            />
          )}
          {result && (
            <>
              <p className="team-summary">
                {result.coveredPeriods.length
                  ? `取込済み期間: ${result.coveredPeriods.map((period) => `${period.periodStart} ～ ${period.periodEnd}`).join("、")}`
                  : "指定期間に有効な入館履歴はありません。"}
                {"（日本時間）"}
              </p>
              <div
                className="access-log-filters"
                role="group"
                aria-label="照合結果の絞り込み"
              >
                {(["mismatch", ...statusOrder, "all"] as Filter[]).map(
                  (value) => {
                    const count =
                      value === "all"
                        ? result.rows.length
                        : value === "mismatch"
                          ? result.rows.length - counts.consistent
                          : counts[value];
                    const label =
                      value === "mismatch"
                        ? `違いがあるもの（${count}）`
                        : value === "all"
                          ? `すべて（${count}）`
                          : `${statusLabels[value]}（${count}）`;
                    return (
                      <button
                        className="button button-secondary"
                        type="button"
                        key={value}
                        aria-pressed={filter === value}
                        onClick={() => setFilter(value)}
                      >
                        {label}
                      </button>
                    );
                  },
                )}
              </div>
              <label className="access-log-search">
                氏名・所属で絞り込む
                <input
                  type="search"
                  value={nameQuery}
                  onChange={(event) => setNameQuery(event.target.value)}
                />
              </label>
              <div
                className="access-log-result-list"
                role="region"
                aria-label="打刻と入館の照合結果"
              >
                {rows.map((row) => (
                  <article
                    className="access-log-result"
                    key={`${row.employeeId}-${row.date}`}
                  >
                    <div className="access-log-result-heading">
                      <strong>{row.displayName}</strong>
                      <span className="tag">{statusLabels[row.status]}</span>
                    </div>
                    <p>{row.departments.join("・") || "所属なし"}</p>
                    <dl>
                      <div>
                        <dt>日付</dt>
                        <dd>{dateLabel(row.date)}（日本時間）</dd>
                      </div>
                      <div>
                        <dt>出社打刻</dt>
                        <dd>{formatTimestamp(row.checkedAt)}</dd>
                      </div>
                      <div>
                        <dt>最初の入館</dt>
                        <dd>{formatTimestamp(row.firstEntryAt)}</dd>
                      </div>
                    </dl>
                  </article>
                ))}
                {rows.length === 0 && (
                  <p className="empty-history">該当する記録はありません。</p>
                )}
              </div>
            </>
          )}
        </section>
      )}
    </section>
  );
}
