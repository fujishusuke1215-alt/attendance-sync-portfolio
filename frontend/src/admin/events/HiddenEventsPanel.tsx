import { useState } from "react";
import { dateLabel, timeLabel, tokyoDate } from "../../calendar";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { useResource } from "../../useResource";
import { hiddenOccurrencesPath, type HiddenOccurrence } from "./eventApi";
import { EventVisibilityAction } from "./EventVisibilityAction";

export function HiddenEventsPanel({
  employee,
  resetAccount,
}: {
  employee: Employee;
  resetAccount: () => void;
}) {
  const { resource, retry } = useResource<{ occurrences: HiddenOccurrence[] }>(
    hiddenOccurrencesPath,
    employee,
  );
  const [result, setResult] = useState("");
  return (
    <section aria-labelledby="hidden-events-title">
      <h2 id="hidden-events-title">非表示の開催回</h2>
      {result && (
        <p role="status" className="notice notice-success">
          {result}
        </p>
      )}
      {resource.kind === "loading" && (
        <p role="status">一覧を確認しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      {resource.kind === "success" &&
        (resource.value.occurrences.length ? (
          <ul className="event-occurrence-list" aria-label="非表示の開催回">
            {resource.value.occurrences.map((occurrence) => (
              <li key={occurrence.id}>
                <span>{occurrence.seriesName}</span>
                <span className="tag tag-quiet">
                  第{occurrence.occurrenceNumber}回
                </span>
                <strong>{occurrence.name}</strong>
                <span className="event-occurrence-dates">
                  {dateLabel(occurrence.startDate)}
                  {occurrence.endDate !== occurrence.startDate &&
                    " ～ " + dateLabel(occurrence.endDate)}
                </span>
                <span className="event-occurrence-dates">
                  非表示日時{" "}
                  <time dateTime={occurrence.hiddenAt}>
                    {dateLabel(tokyoDate(new Date(occurrence.hiddenAt)))}{" "}
                    {timeLabel(occurrence.hiddenAt)}
                  </time>
                  （日本時間）
                </span>
                <EventVisibilityAction
                  target={{ kind: "occurrence", ...occurrence }}
                  hide={false}
                  employee={employee}
                  resetAccount={resetAccount}
                  onChange={(changed) => {
                    setResult(
                      changed
                        ? "開催回を復元しました。"
                        : "開催回はすでに復元されています。",
                    );
                    retry();
                  }}
                />
              </li>
            ))}
          </ul>
        ) : (
          <p>非表示の開催回はありません。</p>
        ))}
    </section>
  );
}
