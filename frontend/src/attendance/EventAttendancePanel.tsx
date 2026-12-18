import { dateLabel } from "../calendar";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { useResource } from "../useResource";
import { EventAttendees } from "./EventAttendees";
import { EventCsvDownload } from "./EventCsvDownload";
import {
  eventAttendanceViewPath,
  type EventCatalog,
  type EventDay,
  type EventOccurrence,
  type EventSeries,
  type EventSelectionState,
} from "./eventAttendanceViewApi";

type Viewer = {
  employee: Employee;
  resetAccount: () => void;
  onAccessDenied: () => void;
};

export function EventAttendancePanel({
  employee,
  resetAccount,
  onAccessDenied,
  selection,
  onSelectionChange,
}: Viewer & {
  selection: EventSelectionState;
  onSelectionChange: (selection: EventSelectionState) => void;
}) {
  const { resource, retry } = useResource<EventCatalog>(
    eventAttendanceViewPath + "/series",
    employee,
    onAccessDenied,
  );

  return (
    <section
      className="card team-card"
      aria-labelledby="event-attendance-title"
    >
      <h1 id="event-attendance-title">社内イベントの出席者</h1>
      <p className="section-help">
        部署を問わず、選んだ日の出席者を表示します。CSVには、出力時点で有効な社員全員の出欠が含まれます。
      </p>
      {resource.kind === "loading" && (
        <p role="status">開催回を確認しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      {resource.kind === "success" &&
        (resource.value.series.length || resource.value.hiddenSeries.length ? (
          <EventSelection
            catalog={resource.value}
            employee={employee}
            resetAccount={resetAccount}
            onAccessDenied={onAccessDenied}
            selection={selection}
            onSelectionChange={onSelectionChange}
          />
        ) : (
          <p className="empty-history">イベントシリーズはまだありません。</p>
        ))}
    </section>
  );
}

function EventSelection({
  catalog,
  employee,
  resetAccount,
  onAccessDenied,
  selection,
  onSelectionChange,
}: Viewer & {
  catalog: EventCatalog;
  selection: EventSelectionState;
  onSelectionChange: (selection: EventSelectionState) => void;
}) {
  const choices = [...catalog.series, ...catalog.hiddenSeries];
  const recommended = catalog.series
    .flatMap((series) =>
      series.occurrences
        .filter(
          (entry) =>
            entry.startDate <= catalog.today && catalog.today <= entry.endDate,
        )
        .map((entry) => ({ seriesId: series.id, occurrence: entry })),
    )
    .sort(
      (a, b) =>
        b.occurrence.todayAttendeeCount - a.occurrence.todayAttendeeCount,
    )[0];
  const seriesId = selection.seriesId ?? recommended?.seriesId ?? choices[0].id;
  const preferredOccurrence = selection.seriesId
    ? selection.occurrenceId
    : recommended?.occurrence.id;
  const order = selection.order ?? "newest";
  const selected = choices.find((entry) => entry.id === seriesId) ?? choices[0];
  const series = catalog.series.find((entry) => entry.id === selected.id);

  return (
    <>
      <div className="event-attendance-controls">
        <label>
          シリーズ
          <select
            value={selected.id}
            onChange={(event) => {
              onSelectionChange({ seriesId: event.target.value, order });
            }}
          >
            {catalog.series.map((entry) => (
              <option key={entry.id} value={entry.id}>
                {entry.name}
              </option>
            ))}
            {catalog.hiddenSeries.length > 0 && (
              <optgroup label="非表示のシリーズ（全日程CSVのみ）">
                {catalog.hiddenSeries.map((entry) => (
                  <option key={entry.id} value={entry.id}>
                    {entry.name}（非表示）
                  </option>
                ))}
              </optgroup>
            )}
          </select>
        </label>
        {series && (
          <label>
            開催回の並べ替え
            <select
              value={order}
              onChange={(event) =>
                onSelectionChange({ ...selection, order: event.target.value })
              }
            >
              <option value="newest">開催日が新しい順</option>
              <option value="oldest">開催日が古い順</option>
            </select>
          </label>
        )}
      </div>
      <EventCsvDownload
        key={"export-" + selected.id}
        path={eventAttendanceViewPath + "/series/" + selected.id + "/export"}
        label="シリーズ全日程の出欠をCSVで保存"
        employee={employee}
        resetAccount={resetAccount}
        onAccessDenied={onAccessDenied}
      />
      {!series ? (
        <p className="empty-history">
          このシリーズは非表示です。全日程の出欠をCSVで保存できます。
        </p>
      ) : series.occurrences.length > 0 ? (
        <OccurrenceSelection
          key={series.id}
          series={series}
          order={order}
          today={catalog.today}
          preferredOccurrence={preferredOccurrence}
          selection={selection}
          onSelectionChange={(next) =>
            onSelectionChange({
              ...next,
              seriesId: selected.id,
            })
          }
          employee={employee}
          resetAccount={resetAccount}
          onAccessDenied={onAccessDenied}
        />
      ) : (
        <p className="empty-history">表示できる開催回はありません。</p>
      )}
    </>
  );
}

function OccurrenceSelection({
  series,
  order,
  today,
  preferredOccurrence,
  selection,
  onSelectionChange,
  employee,
  resetAccount,
  onAccessDenied,
}: Viewer & {
  series: EventSeries;
  order: string;
  today: string;
  preferredOccurrence?: string;
  selection: EventSelectionState;
  onSelectionChange: (selection: EventSelectionState) => void;
}) {
  // The catalog is already in chronological order with stable ordering for ties.
  const newestFirst = [...series.occurrences].sort((a, b) =>
    b.startDate.localeCompare(a.startDate),
  );
  const activeToday = series.occurrences.find(
    (entry) => entry.startDate <= today && today <= entry.endDate,
  );
  const occurrenceId =
    preferredOccurrence ?? activeToday?.id ?? newestFirst[0].id;
  const occurrences = order === "oldest" ? series.occurrences : newestFirst;
  const occurrence =
    occurrences.find((entry) => entry.id === occurrenceId) ?? occurrences[0];

  return (
    <>
      <div className="event-attendance-controls">
        <label>
          開催回
          <select
            value={occurrence.id}
            onChange={(event) =>
              onSelectionChange({
                ...selection,
                occurrenceId: event.target.value,
                date: undefined,
              })
            }
          >
            {occurrences.map((entry) => (
              <option key={entry.id} value={entry.id}>
                {entry.name}（{entry.startDate}
                {entry.endDate === entry.startDate
                  ? ""
                  : " ～ " + entry.endDate}
                ）
              </option>
            ))}
          </select>
        </label>
      </div>
      {occurrence.startDate <= today ? (
        <OccurrenceDay
          key={occurrence.id}
          occurrence={occurrence}
          today={today}
          date={selection.date}
          onDateChange={(date) =>
            onSelectionChange({
              ...selection,
              occurrenceId: occurrence.id,
              date,
            })
          }
          employee={employee}
          resetAccount={resetAccount}
          onAccessDenied={onAccessDenied}
        />
      ) : (
        <p className="empty-history">
          開催日前のため、出席記録はまだありません。
        </p>
      )}
    </>
  );
}

function OccurrenceDay({
  occurrence,
  today,
  date: selectedDate,
  onDateChange,
  employee,
  resetAccount,
  onAccessDenied,
}: Viewer & {
  occurrence: EventOccurrence;
  today: string;
  date?: string;
  onDateChange: (date: string) => void;
}) {
  const lastDay = today < occurrence.endDate ? today : occurrence.endDate;
  const date = selectedDate ?? lastDay;

  return (
    <>
      <div className="event-attendance-controls">
        <label>
          出席を見る日付
          <input
            type="date"
            min={occurrence.startDate}
            max={lastDay}
            value={date}
            onChange={(event) => onDateChange(event.target.value)}
          />
        </label>
      </div>
      {date >= occurrence.startDate && date <= lastDay ? (
        <EventDayResult
          key={date}
          occurrenceId={occurrence.id}
          date={date}
          employee={employee}
          resetAccount={resetAccount}
          onAccessDenied={onAccessDenied}
        />
      ) : (
        <Failure code="invalid_event_date" />
      )}
    </>
  );
}

function EventDayResult({
  occurrenceId,
  date,
  employee,
  resetAccount,
  onAccessDenied,
}: Viewer & { occurrenceId: string; date: string }) {
  const { resource, retry } = useResource<EventDay>(
    eventAttendanceViewPath +
      "/occurrences/" +
      occurrenceId +
      "?" +
      new URLSearchParams({ date }),
    employee,
    onAccessDenied,
  );
  if (resource.kind === "loading")
    return <p role="status">出席者を確認しています。</p>;
  if (resource.kind === "error") {
    return (
      <Failure code={resource.code} retry={retry} resetAccount={resetAccount} />
    );
  }

  const { event, date: shown } = resource.value;
  return (
    <section
      className="event-attendance-result"
      aria-label={event.occurrenceName + "の出席結果"}
    >
      <h2>{event.occurrenceName}</h2>
      <p className="team-summary">{dateLabel(shown)} · 日本時間</p>
      <EventCsvDownload
        path={
          eventAttendanceViewPath +
          "/occurrences/" +
          event.occurrenceId +
          "/export?" +
          new URLSearchParams({ date: shown })
        }
        label="この日の出欠をCSVで保存"
        employee={employee}
        resetAccount={resetAccount}
        onAccessDenied={onAccessDenied}
      />
      <EventAttendees event={event} />
    </section>
  );
}
