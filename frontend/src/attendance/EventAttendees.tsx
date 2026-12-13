import { timeLabel } from "../calendar";
import type { DailyEvent } from "./eventAttendanceViewApi";

export function EventAttendees({
  event,
  emptyMessage = "この日の出席者はいません。",
}: {
  event: DailyEvent;
  emptyMessage?: string;
}) {
  if (event.attendees.length === 0) {
    return <p className="empty-history">{emptyMessage}</p>;
  }

  return (
    <ul
      className="team-members event-attendees"
      aria-label={event.occurrenceName + "の出席者"}
    >
      {event.attendees.map((attendee) => (
        <li key={attendee.employeeId}>
          <div className="team-member-name">
            <strong>{attendee.displayName}</strong>
            <span>{attendee.departments.join("・") || "所属なし"}</span>
          </div>
          <time dateTime={attendee.recordedAt}>
            {timeLabel(attendee.recordedAt)}
          </time>
        </li>
      ))}
    </ul>
  );
}
