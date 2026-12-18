import { EventAttendees } from "./attendance/EventAttendees";
import type { DailyEvent } from "./attendance/eventAttendanceViewApi";
import type { Employee } from "./identity/demoAccounts";
import { dateLabel, timeLabel, tokyoDate } from "./calendar";
import { Failure } from "./Failure";
import { useResource } from "./useResource";

interface TeamAttendance {
  date: string;
  events: DailyEvent[];
  members: Array<
    { employeeId: string; displayName: string; departments: string[] } & (
      | { status: "checked_in"; checkedAt: string }
      | { status: "not_yet"; checkedAt: null }
    )
  >;
}

type Props = { employee: Employee; resetAccount: () => void };

export function TeamAttendancePanel({
  employee,
  resetAccount,
  date,
  setDate,
}: Props & { date: string; setDate: (date: string) => void }) {
  const today = tokyoDate();

  return (
    <section className="card team-card">
      <h1>担当部署の出勤状況</h1>
      <p className="section-help">
        担当部署とその配下の社員を表示しています。日付を選ぶと、その日の出社時刻とイベントへの出席を確認できます。
      </p>
      <div className="team-date-controls">
        <label htmlFor="team-date">対象日</label>
        <input
          id="team-date"
          type="date"
          value={date}
          max={today}
          onChange={(event) => setDate(event.target.value)}
        />
        <button
          className="button button-secondary"
          onClick={() => setDate(today)}
          disabled={date === today}
        >
          今日
        </button>
      </div>
      {date && date <= today ? (
        <TeamResults
          key={date}
          date={date}
          employee={employee}
          resetAccount={resetAccount}
        />
      ) : (
        <Failure code="invalid_date" />
      )}
    </section>
  );
}

function TeamResults({
  date,
  employee,
  resetAccount,
}: Props & { date: string }) {
  const { resource, retry } = useResource<TeamAttendance>(
    "/api/v1/team-attendance?" + new URLSearchParams({ date }),
    employee,
  );

  if (resource.kind === "loading")
    return <p role="status">出勤状況を確認しています。</p>;
  if (resource.kind === "error")
    return (
      <Failure code={resource.code} retry={retry} resetAccount={resetAccount} />
    );

  const { members, events } = resource.value;
  const checkedIn = members.filter(
    (member) => member.status === "checked_in",
  ).length;
  return (
    <>
      {members.length === 0 ? (
        <p className="empty-history">担当部署に表示できる社員がいません。</p>
      ) : (
        <>
          <p className="team-summary" aria-live="polite">
            <span>{dateLabel(resource.value.date)} · 日本時間</span>
            <strong>
              {members.length}人中{checkedIn}人が打刻済み
            </strong>
          </p>
          <ul className="team-members" aria-label="担当メンバーの出勤状況">
            {members.map((member) => (
              <li key={member.employeeId}>
                <div className="team-member-name">
                  <strong>{member.displayName}</strong>
                  <span>{member.departments.join("・")}</span>
                </div>
                <span
                  className={
                    member.checkedAt ? "tag tag-good" : "tag tag-quiet"
                  }
                >
                  {member.checkedAt ? "打刻済み" : "未打刻"}
                </span>
                {member.checkedAt ? (
                  <time dateTime={member.checkedAt}>
                    {timeLabel(member.checkedAt)}
                  </time>
                ) : (
                  <span className="team-no-time" aria-label="打刻時刻なし">
                    –
                  </span>
                )}
              </li>
            ))}
          </ul>
        </>
      )}
      {events.length > 0 && (
        <section
          className="event-attendance-result"
          aria-labelledby="team-events-title"
        >
          <h2 id="team-events-title">選択日のイベント出席</h2>
          {events.map((event) => (
            <section className="team-event" key={event.occurrenceId}>
              <h3>{event.occurrenceName}</h3>
              <p>{event.seriesName}</p>
              <EventAttendees
                event={event}
                emptyMessage="この日は担当部署からの出席者はいません。"
              />
            </section>
          ))}
        </section>
      )}
    </>
  );
}
