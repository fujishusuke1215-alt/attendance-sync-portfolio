import { useState } from "react";
import { tokyoDate } from "../calendar";
import type { Employee } from "../identity/demoAccounts";
import { TeamAttendancePanel } from "../TeamAttendancePanel";
import { EventAttendancePanel } from "./EventAttendancePanel";
import type { EventSelectionState } from "./eventAttendanceViewApi";

export function AttendanceWorkspace({
  employee,
  canViewTeam,
  canViewEvents,
  resetAccount,
  onEventAccessDenied,
}: {
  employee: Employee;
  canViewTeam: boolean;
  canViewEvents: boolean;
  resetAccount: () => void;
  onEventAccessDenied: () => void;
}) {
  const [requested, setRequested] = useState<"team" | "events">(
    canViewTeam ? "team" : "events",
  );
  const [date, setDate] = useState(tokyoDate);
  const [eventSelection, setEventSelection] = useState<EventSelectionState>({});
  const active =
    canViewTeam && (!canViewEvents || requested === "team") ? "team" : "events";

  return (
    <div className="stack">
      <nav className="tabs" aria-label="出欠管理の機能">
        {canViewTeam && (
          <button
            aria-pressed={active === "team"}
            onClick={() => setRequested("team")}
          >
            出勤管理
          </button>
        )}
        {canViewEvents && (
          <button
            aria-pressed={active === "events"}
            onClick={() => setRequested("events")}
          >
            イベント管理
          </button>
        )}
      </nav>
      {active === "team" ? (
        <TeamAttendancePanel
          employee={employee}
          resetAccount={resetAccount}
          date={date}
          setDate={setDate}
        />
      ) : (
        <EventAttendancePanel
          employee={employee}
          resetAccount={resetAccount}
          onAccessDenied={onEventAccessDenied}
          selection={eventSelection}
          onSelectionChange={setEventSelection}
        />
      )}
    </div>
  );
}
