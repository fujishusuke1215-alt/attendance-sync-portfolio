import { useState } from "react";
import { dateLabel, timeLabel, tokyoDate } from "../../calendar";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { useResource } from "../../useResource";
import { EventVisibilityAction } from "./EventVisibilityAction";
import { hiddenSeriesPath, type HiddenSeries } from "./eventApi";

export function HiddenSeriesPanel({
  employee,
  resetAccount,
}: {
  employee: Employee;
  resetAccount: () => void;
}) {
  const { resource, retry } = useResource<{ series: HiddenSeries[] }>(
    hiddenSeriesPath,
    employee,
  );
  const [result, setResult] = useState("");
  return (
    <section aria-labelledby="hidden-series-title">
      <h2 id="hidden-series-title">非表示のシリーズ</h2>
      <p>
        シリーズや配下の開催回を操作するには、先にシリーズを復元してください。
      </p>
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
        (resource.value.series.length ? (
          <ul className="event-occurrence-list" aria-label="非表示のシリーズ">
            {resource.value.series.map((series) => (
              <li key={series.id}>
                <strong>{series.name}</strong>
                <span className="event-occurrence-dates">
                  非表示日時{" "}
                  <time dateTime={series.hiddenAt}>
                    {dateLabel(tokyoDate(new Date(series.hiddenAt)))}{" "}
                    {timeLabel(series.hiddenAt)}
                  </time>
                  （日本時間）
                </span>
                <EventVisibilityAction
                  target={{ kind: "series", ...series }}
                  hide={false}
                  employee={employee}
                  resetAccount={resetAccount}
                  onChange={(changed) => {
                    setResult(
                      changed
                        ? "シリーズを復元しました。"
                        : "シリーズはすでに復元されています。",
                    );
                    retry();
                  }}
                />
              </li>
            ))}
          </ul>
        ) : (
          <p>非表示のシリーズはありません。</p>
        ))}
    </section>
  );
}
