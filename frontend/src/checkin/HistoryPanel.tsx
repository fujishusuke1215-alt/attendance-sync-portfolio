import {
  dateLabel,
  monthLabel,
  timeLabel,
  tokyoMonth,
  shiftMonth,
} from "../calendar";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { useResource } from "../useResource";
import { checkInsPath, type MonthHistory } from "./checkInApi";

export function HistoryPanel({
  employee,
  month,
  stamp,
  resetAccount,
  setMonth,
}: {
  employee: Employee;
  month: string;
  stamp: string;
  resetAccount: () => void;
  setMonth: (month: string) => void;
}) {
  return (
    <section className="card history-card">
      <h1>月別履歴</h1>
      <div className="month-controls">
        <button
          className="button button-secondary"
          onClick={() => setMonth(shiftMonth(month, -1))}
        >
          前の月
        </button>
        <strong aria-live="polite">{monthLabel(month)}</strong>
        <button
          className="button button-secondary"
          disabled={month >= tokyoMonth()}
          onClick={() => setMonth(shiftMonth(month, 1))}
        >
          次の月
        </button>
      </div>
      <History
        key={month + stamp}
        month={month}
        employee={employee}
        resetAccount={resetAccount}
      />
    </section>
  );
}

function History({
  month,
  employee,
  resetAccount,
}: {
  month: string;
  employee: Employee;
  resetAccount: () => void;
}) {
  const { resource, retry } = useResource<MonthHistory>(
    checkInsPath + "?month=" + month,
    employee,
  );
  if (resource.kind === "loading")
    return <p role="status">履歴を確認しています。</p>;
  if (resource.kind === "error")
    return (
      <Failure code={resource.code} retry={retry} resetAccount={resetAccount} />
    );
  if (resource.value.items.length === 0)
    return <p className="empty-history">この月の打刻はありません。</p>;

  return (
    <>
      <p className="history-caption">
        {resource.value.items.length}日分の打刻 · 日本時間
      </p>
      <ul className="records" aria-label="月内の打刻">
        {resource.value.items.map((record) => (
          <li key={record.date}>
            <span>{dateLabel(record.date)}</span>
            <time dateTime={record.checkedAt}>
              {timeLabel(record.checkedAt)}
            </time>
          </li>
        ))}
      </ul>
    </>
  );
}
