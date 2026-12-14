import { useCallback, useState } from "react";
import { AttendanceQrPanel } from "./admin/AttendanceQrPanel";
import { AdminEventsPanel } from "./admin/events/AdminEventsPanel";
import { PermissionPanel } from "./admin/PermissionPanel";
import { AttendanceWorkspace } from "./attendance/AttendanceWorkspace";
import { AccessLogPanel } from "./accesslog/AccessLogPanel";
import { tokyoMonth } from "./calendar";
import { HistoryPanel } from "./checkin/HistoryPanel";
import { EventReceiptPanel } from "./checkin/EventReceiptPanel";
import { TodayPanel } from "./checkin/TodayPanel";
import type { QrFeedback } from "./checkin/useQrCheckIn";
import type { Employee } from "./identity/demoAccounts";
import { useResource } from "./useResource";
import { Failure } from "./Failure";
import { DemoDeliveryPanel } from "./admin/DemoDeliveryPanel";

interface EmployeeProfile {
  displayName: string;
  administrator: boolean;
  canViewTeamAttendance: boolean;
  canViewEventAttendance: boolean;
  zacStatus: "pending" | "linked" | "demo";
}

export function Dashboard({
  employee,
  managementEnabled,
  publicDemo,
  feedback,
  resetAccount,
  retryPunch,
}: {
  employee: Employee;
  managementEnabled: boolean;
  publicDemo: boolean;
  feedback?: QrFeedback;
  resetAccount: () => void;
  retryPunch: () => void;
}) {
  const [view, setView] = useState<
    | "today"
    | "history"
    | "attendance"
    | "permissions"
    | "attendance-qr"
    | "events"
    | "access-logs"
    | "demo-delivery"
  >("today");
  const [selfRevoked, setSelfRevoked] = useState(false);
  const [eventAccessCheckedAgain, setEventAccessCheckedAgain] = useState(false);
  const { resource: profile, retry: refreshProfile } =
    useResource<EmployeeProfile>("/api/v1/me", employee);
  const canViewTeam =
    profile.kind === "success" && profile.value.canViewTeamAttendance;
  const canViewEvents =
    profile.kind === "success" && profile.value.canViewEventAttendance;
  const canManage =
    managementEnabled &&
    profile.kind === "success" &&
    profile.value.administrator;
  const eventAccessDenied = useCallback(() => {
    setEventAccessCheckedAgain(true);
    refreshProfile();
  }, [refreshProfile]);
  const managementView =
    view === "permissions" ||
    view === "attendance-qr" ||
    view === "events" ||
    view === "demo-delivery";
  const canOpenAccessLogs = canViewTeam || canManage;
  const viewUnavailable =
    profile.kind !== "loading" &&
    ((managementView && !canManage) ||
      (view === "attendance" && !canViewTeam && !canViewEvents) ||
      (view === "access-logs" && !canOpenAccessLogs));
  const activeView = viewUnavailable ? "today" : view;
  const [month, setMonth] = useState(tokyoMonth);
  const stamp =
    feedback?.scope === "office" &&
    (feedback.kind === "created" || feedback.kind === "existing")
      ? feedback.record.checkedAt
      : "initial";

  return (
    <>
      {profile.kind === "success" && profile.value.zacStatus === "pending" && (
        <p className="notice notice-quiet" role="status">
          ZAC連携待ちです。出社打刻と本人の履歴のみ利用できます。
        </p>
      )}
      <nav className="tabs" aria-label="出社ノートのメニュー">
        <button
          aria-pressed={activeView === "today"}
          onClick={() => setView("today")}
        >
          今日の出社
        </button>
        <button
          aria-pressed={activeView === "history"}
          onClick={() => setView("history")}
        >
          月別履歴
        </button>
        {(canViewTeam || canViewEvents) && (
          <button
            aria-pressed={activeView === "attendance"}
            onClick={() => setView("attendance")}
          >
            出欠管理
          </button>
        )}
        {canManage && (
          <>
            <button
              aria-pressed={activeView === "permissions"}
              onClick={() => setView("permissions")}
            >
              権限管理
            </button>
            <button
              aria-pressed={activeView === "attendance-qr"}
              onClick={() => setView("attendance-qr")}
            >
              出社打刻用QR
            </button>
            <button
              aria-pressed={activeView === "events"}
              onClick={() => setView("events")}
            >
              イベント作成・QR管理
            </button>
            {publicDemo && (
              <button
                aria-pressed={activeView === "demo-delivery"}
                onClick={() => setView("demo-delivery")}
              >
                組織同期・模擬送信
              </button>
            )}
          </>
        )}
        {canOpenAccessLogs && (
          <button
            aria-pressed={activeView === "access-logs"}
            onClick={() => setView("access-logs")}
          >
            入館照合
          </button>
        )}
      </nav>
      {selfRevoked && (
        <p className="notice notice-success" role="status">
          自分の管理者権限を解除しました。
        </p>
      )}
      {eventAccessCheckedAgain && profile.kind === "loading" && (
        <p role="status">閲覧権限を確認し直しています。</p>
      )}
      {eventAccessCheckedAgain && profile.kind === "error" && (
        <Failure
          code={profile.code}
          retry={refreshProfile}
          resetAccount={resetAccount}
        />
      )}
      {eventAccessCheckedAgain &&
        profile.kind === "success" &&
        !canViewEvents && (
          <p className="notice" role="status">
            イベント担当者権限が解除されたため、イベント管理を閉じました。
          </p>
        )}
      {activeView === "today" ? (
        <div className="stack">
          {feedback?.scope === "event" && (
            <EventReceiptPanel
              feedback={feedback}
              retry={retryPunch}
              resetAccount={resetAccount}
            />
          )}
          <TodayPanel
            employee={employee}
            feedback={feedback?.scope === "office" ? feedback : undefined}
            stamp={stamp}
            resetAccount={resetAccount}
            retryPunch={retryPunch}
          />
        </div>
      ) : activeView === "attendance" ? (
        (canViewTeam || canViewEvents) && (
          <AttendanceWorkspace
            employee={employee}
            canViewTeam={canViewTeam}
            canViewEvents={canViewEvents}
            resetAccount={resetAccount}
            onEventAccessDenied={eventAccessDenied}
          />
        )
      ) : activeView === "attendance-qr" ? (
        <AttendanceQrPanel employee={employee} resetAccount={resetAccount} />
      ) : activeView === "events" ? (
        <AdminEventsPanel employee={employee} resetAccount={resetAccount} />
      ) : activeView === "permissions" ? (
        <PermissionPanel
          employee={employee}
          publicDemo={publicDemo}
          resetAccount={resetAccount}
          permissionsChanged={(revoked) => {
            if (revoked) {
              setSelfRevoked(true);
              setView("today");
            }
            refreshProfile();
          }}
        />
      ) : activeView === "demo-delivery" && publicDemo ? (
        <DemoDeliveryPanel
          employee={employee}
          resetAccount={resetAccount}
          permissionsChanged={(revoked) => {
            if (revoked) setView("today");
            refreshProfile();
          }}
        />
      ) : activeView === "access-logs" ? (
        <AccessLogPanel
          employee={employee}
          canView={canViewTeam}
          canImport={canManage}
          resetAccount={resetAccount}
          publicDemo={publicDemo}
        />
      ) : (
        <HistoryPanel
          employee={employee}
          month={month}
          stamp={stamp}
          resetAccount={resetAccount}
          setMonth={setMonth}
        />
      )}
    </>
  );
}
