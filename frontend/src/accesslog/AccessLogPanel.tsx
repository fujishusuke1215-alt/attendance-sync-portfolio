import {
  useCallback,
  useDeferredValue,
  useEffect,
  useMemo,
  useRef,
  useState,
  type FormEvent,
} from "react";
import { errorCode } from "../api";
import { dateLabel, timeLabel, tokyoDate } from "../calendar";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import {
  accessLogMaxUploadBytes,
  listAccessLogImports,
  reconcileAccessLogs,
  uploadAccessLog,
  type AccessLogImport,
  type AccessLogReconciliation,
  type ReconciliationStatus,
} from "./accessLogApi";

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

function recentRange(today: string) {
  const end = Date.parse(`${today}T00:00:00Z`);
  return {
    from: new Date(end - 13 * 86_400_000).toISOString().slice(0, 10),
    to: today,
  };
}

function rangeError(from: string, to: string) {
  if (!from || !to) return "開始日と終了日を入力してください。";
  if (from > to) return "開始日は終了日以前にしてください。";
  const days =
    (Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) /
      86_400_000 +
    1;
  return days > 62 ? "照合できる期間は最大62日です。" : null;
}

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

function latestActiveImport(imports: readonly AccessLogImport[]) {
  return [...imports]
    .filter((item) => item.status === "active")
    .sort((a, b) => b.periodEnd.localeCompare(a.periodEnd))[0];
}

export function AccessLogPanel({
  employee,
  canView,
  canImport,
  resetAccount,
  publicDemo = false,
}: {
  employee: Employee;
  canView: boolean;
  canImport: boolean;
  resetAccount: () => void;
  publicDemo?: boolean;
}) {
  const initial = recentRange(tokyoDate());
  const [from, setFrom] = useState(initial.from);
  const [to, setTo] = useState(initial.to);
  const [imports, setImports] = useState<AccessLogImport[]>([]);
  const [result, setResult] = useState<AccessLogReconciliation | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [filter, setFilter] = useState<Filter>("mismatch");
  const [nameQuery, setNameQuery] = useState("");
  const [uploadError, setUploadError] = useState<string | null>(null);
  const [reconcileError, setReconcileError] = useState<string | null>(null);
  const [historyError, setHistoryError] = useState<string | null>(null);
  const [isLoadingHistory, setIsLoadingHistory] = useState(false);
  const [isUploading, setIsUploading] = useState(false);
  const [isReconciling, setIsReconciling] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);

  const reconcile = useCallback(
    async (rangeFrom: string, rangeTo: string) => {
      const invalid = rangeError(rangeFrom, rangeTo);
      if (invalid) {
        setReconcileError(invalid);
        return;
      }
      setIsReconciling(true);
      setReconcileError(null);
      try {
        setResult(await reconcileAccessLogs(employee, rangeFrom, rangeTo));
      } catch (error) {
        setReconcileError(errorCode(error));
      } finally {
        setIsReconciling(false);
      }
    },
    [employee],
  );

  const refreshHistory = useCallback(async () => {
    setIsLoadingHistory(true);
    setHistoryError(null);
    try {
      const items = await listAccessLogImports(employee);
      setImports(items);
      return items;
    } catch (error) {
      setHistoryError(errorCode(error));
      return [];
    } finally {
      setIsLoadingHistory(false);
    }
  }, [employee]);

  useEffect(() => {
    if (!canImport) return;
    let active = true;
    void (async () => {
      const items = await refreshHistory();
      if (!active || !canView) return;
      const latest = latestActiveImport(items);
      const selected = latest
        ? { from: latest.periodStart, to: latest.periodEnd }
        : recentRange(tokyoDate());
      setFrom(selected.from);
      setTo(selected.to);
      await reconcile(selected.from, selected.to);
    })();
    return () => {
      active = false;
    };
  }, [canImport, canView, employee, reconcile, refreshHistory]);

  useEffect(() => {
    if (!canImport && canView) {
      const selected = recentRange(tokyoDate());
      setFrom(selected.from);
      setTo(selected.to);
      void reconcile(selected.from, selected.to);
    }
  }, [canImport, canView, employee, reconcile]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!file) return;
    if (file.size > accessLogMaxUploadBytes) {
      setUploadError("access_log_too_large");
      return;
    }
    setIsUploading(true);
    setUploadError(null);
    try {
      const imported = await uploadAccessLog(employee, file);
      setFile(null);
      if (fileInput.current) fileInput.current.value = "";
      const updatedHistory = await refreshHistory();
      setImports((current) =>
        updatedHistory.length > 0 ? updatedHistory : [imported, ...current],
      );
      setFrom(imported.periodStart);
      setTo(imported.periodEnd);
      if (canView) await reconcile(imported.periodStart, imported.periodEnd);
    } catch (error) {
      setUploadError(errorCode(error));
    } finally {
      setIsUploading(false);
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
        出勤管理と同じ担当範囲で、社員ごとの打刻と最初の入館時刻を照合します。
        元CSVとカード番号は保存しません。
      </p>

      {canImport && (
        <>
          <form
            className="access-log-upload"
            onSubmit={(event) => void submit(event)}
          >
            <h2>入館履歴の取込</h2>
            <p>
              CSVのみ（UTF-8またはShift_JIS、20
              MiB以下）。対象期間は毎月1〜10日、11〜20日、21日〜月末です。
            </p>
            {publicDemo && (
              <button
                className="button button-secondary"
                type="button"
                onClick={downloadFictionalCsv}
              >
                架空の入館CSVをダウンロード
              </button>
            )}
            <label>
              CSVファイル
              <input
                ref={fileInput}
                type="file"
                accept=".csv,text/csv"
                aria-label="入館履歴CSV"
                onChange={(event) => setFile(event.target.files?.[0] ?? null)}
              />
            </label>
            <button
              className="button"
              type="submit"
              disabled={!file || isUploading}
            >
              {isUploading ? "取込中…" : "CSVを取り込む"}
            </button>
            {file && (
              <p role="status">
                選択中: {file.name}（{Math.ceil(file.size / 1024)} KiB）
              </p>
            )}
            {uploadError && <Failure code={uploadError} />}
          </form>

          <section
            className="access-log-history"
            aria-labelledby="access-log-history-title"
          >
            <h2 id="access-log-history-title">取込履歴</h2>
            {historyError && (
              <Failure
                code={historyError}
                retry={() => void refreshHistory()}
                resetAccount={resetAccount}
              />
            )}
            {isLoadingHistory ? (
              <p role="status">取込履歴を読み込んでいます。</p>
            ) : imports.length ? (
              <div
                className="access-log-history-list"
                role="list"
                aria-label="入館CSVの取込履歴"
              >
                {imports.map((item) => (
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
                      {formatImportedAt(item.uploadedAt)}（JST）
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
          照合結果を閲覧するには、出勤管理と同じ部署の閲覧範囲が必要です。管理者権限だけでは全社員の結果を閲覧できません。
        </p>
      ) : (
        <section
          className="access-log-results"
          aria-labelledby="access-log-results-title"
        >
          <h2 id="access-log-results-title">打刻との照合結果</h2>
          <form
            className="team-date-controls"
            onSubmit={(event) => {
              event.preventDefault();
              void reconcile(from, to);
            }}
          >
            <label>
              開始日
              <input
                aria-label="照合開始日"
                type="date"
                value={from}
                onChange={(event) => setFrom(event.target.value)}
              />
            </label>
            <label>
              終了日
              <input
                aria-label="照合終了日"
                type="date"
                value={to}
                onChange={(event) => setTo(event.target.value)}
              />
            </label>
            <button
              className="button button-secondary"
              type="submit"
              disabled={isReconciling}
            >
              {isReconciling ? "照合中…" : "照合する"}
            </button>
          </form>
          {reconcileError && (
            <Failure
              code={reconcileError}
              retry={() => void reconcile(from, to)}
              resetAccount={resetAccount}
            />
          )}
          {result && (
            <>
              <p className="team-summary">
                {result.coveredPeriods.length
                  ? `取込済み期間: ${result.coveredPeriods.map((period) => `${period.periodStart} ～ ${period.periodEnd}`).join("、")}`
                  : "指定期間に有効な入館履歴はありません。"}
                {" · JST · 土日と登録済み休日を除外"}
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
                        ? `ズレのみ（${count}）`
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

function downloadFictionalCsv() {
  const today = tokyoDate();
  const [year, month, day] = today.split("-").map(Number);
  const periodStart = day <= 10 ? 1 : day <= 20 ? 11 : 21;
  const lastDay = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const periodEnd = day <= 10 ? 10 : day <= 20 ? 20 : lastDay;
  const dateText = (value: number) => `${year}/${month}/${value}`;
  const lines = [
    `通行日時：${dateText(periodStart)} 0:00～${dateText(periodEnd)} 23:59`,
    "通行日時,通行内容,個人番号",
    `${dateText(day)} 08:55,入室,DEMO-CARD-A-1`,
    `${dateText(day)} 08:52,入室,DEMO-CARD-A-2`,
    `${dateText(day)} 09:00,入室,DEMO-CARD-B-1`,
    `${dateText(day)} 09:10,退室,DEMO-CARD-A-1`,
  ];
  const blob = new Blob(["\uFEFF" + lines.join("\r\n") + "\r\n"], {
    type: "text/csv;charset=utf-8",
  });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = `fictional-access-${today.replaceAll("-", "")}.csv`;
  link.click();
  URL.revokeObjectURL(url);
}
