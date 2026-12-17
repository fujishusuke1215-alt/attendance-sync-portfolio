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

const menu = [
  ["today", "今日の出社"],
  ["history", "月別履歴"],
  ["attendance", "出欠管理"],
  ["permissions", "権限管理"],
  ["attendance-qr", "出社打刻用QR"],
  ["events", "イベント作成・QR管理"],
  ["demo-delivery", "組織同期・模擬送信"],
  ["access-logs", "入館照合"],
] as const;

type View = (typeof menu)[number][0];

export function Dashboard({
  employee,
  managementEnabled,
  officeRevision,
  publicDemo,
  initialView = "today",
  feedback,
  resetAccount,
  retryPunch,
}: {
  employee: Employee;
  managementEnabled: boolean;
  officeRevision: number;
  publicDemo: boolean;
  initialView?: View;
  feedback?: QrFeedback;
  resetAccount: () => void;
  retryPunch: () => void;
}) {
  const [view, setView] = useState<View>(initialView);
  const [selfRevoked, setSelfRevoked] = useState(false);
  const [eventAccessCheckedAgain, setEventAccessCheckedAgain] = useState(false);
  const { resource: profile, retry: refreshProfile } =
    useResource<EmployeeProfile>("/api/v1/me", employee);
  const canViewTeam =
    managementEnabled &&
    profile.kind === "success" &&
    profile.value.canViewTeamAttendance;
  const canViewEvents =
    managementEnabled &&
    profile.kind === "success" &&
    profile.value.canViewEventAttendance;
  const canManage =
    managementEnabled &&
    profile.kind === "success" &&
    profile.value.administrator;
  const eventAccessDenied = useCallback(() => {
    setEventAccessCheckedAgain(true);
    refreshProfile();
  }, [refreshProfile]);
  const [accessDenied, setAccessDenied] = useState(false);
  const accessLogDenied = useCallback(() => {
    setAccessDenied(true);
    setView("today");
    refreshProfile();
  }, [refreshProfile]);
  const available: Record<View, boolean> = {
    today: true,
    history: true,
    attendance: canViewTeam || canViewEvents,
    permissions: canManage,
    "attendance-qr": canManage,
    events: canManage,
    "demo-delivery": publicDemo && canManage,
    "access-logs": canViewTeam || canManage,
  };
  const activeView =
    profile.kind === "loading" || available[view] ? view : "today";
  const [month, setMonth] = useState(tokyoMonth);
  const receipt =
    feedback?.scope === "office" &&
    (feedback.kind === "created" || feedback.kind === "existing")
      ? feedback.record.checkedAt
      : feedback?.kind === "error"
        ? feedback.code
        : "initial";
  const stamp = officeRevision + ":" + receipt;

  const account = { employee, resetAccount };

  function renderPanel() {
    switch (activeView) {
      case "attendance":
        return (
          available.attendance && (
            <AttendanceWorkspace
              {...account}
              canViewTeam={canViewTeam}
              canViewEvents={canViewEvents}
              onEventAccessDenied={eventAccessDenied}
            />
          )
        );
      case "attendance-qr":
        return <AttendanceQrPanel {...account} publicDemo={publicDemo} />;
      case "events":
        return <AdminEventsPanel {...account} publicDemo={publicDemo} />;
      case "permissions":
        return (
          <PermissionPanel
            {...account}
            publicDemo={publicDemo}
            permissionsChanged={(revoked) => {
              if (revoked) {
                setSelfRevoked(true);
                setView("today");
              }
              refreshProfile();
            }}
          />
        );
      case "demo-delivery":
        return (
          <DemoDeliveryPanel {...account} onAccessDenied={refreshProfile} />
        );
      case "access-logs":
        return (
          <AccessLogPanel
            {...account}
            canView={canViewTeam}
            canImport={canManage}
            onAccessDenied={accessLogDenied}
            publicDemo={publicDemo}
          />
        );
      case "history":
        return (
          <HistoryPanel
            {...account}
            month={month}
            stamp={stamp}
            setMonth={setMonth}
          />
        );
      case "today":
        return (
          <div className="stack">
            {feedback?.scope === "event" && (
              <EventReceiptPanel
                feedback={feedback}
                retry={retryPunch}
                resetAccount={resetAccount}
              />
            )}
            <TodayPanel
              {...account}
              publicDemo={publicDemo}
              feedback={feedback?.scope === "office" ? feedback : undefined}
              stamp={stamp}
              retryPunch={retryPunch}
            />
          </div>
        );
    }
  }

  return (
    <>
      {profile.kind === "success" && profile.value.zacStatus === "pending" && (
        <p className="notice notice-quiet" role="status">
          ZAC連携待ちです。出社打刻と本人の履歴のみ利用できます。
        </p>
      )}
      <nav className="tabs" aria-label="出社ノートのメニュー">
        {menu
          .filter(([id]) => available[id])
          .map(([id, label]) => (
            <button
              key={id}
              aria-pressed={activeView === id}
              onClick={() => {
                setAccessDenied(false);
                setView(id);
              }}
            >
              {label}
            </button>
          ))}
      </nav>
      {accessDenied && (
        <p className="notice" role="alert">
          入館照合の閲覧範囲がありません。または取込権限が変更されました。利用できるメニューを確認してください。
        </p>
      )}
      {selfRevoked && (
        <p className="notice notice-success" role="status">
          自分の管理者権限を解除しました。
        </p>
      )}
      {eventAccessCheckedAgain && profile.kind === "loading" && (
        <p role="status">閲覧権限を確認し直しています。</p>
      )}
      {profile.kind === "error" && (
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
      {renderPanel()}
      {publicDemo &&
        profile.kind === "success" &&
        profile.value.zacStatus === "pending" &&
        ((activeView === "today" &&
          feedback?.scope === "office" &&
          (feedback.kind === "created" || feedback.kind === "existing")) ||
          activeView === "history") && (
          <section
            className="notice notice-quiet demo-next-step"
            aria-label="次の体験"
          >
            {activeView === "today" ? (
              <>
                <p>月別履歴で打刻時刻を確認できます。</p>
                <button
                  className="button button-secondary"
                  onClick={() => setView("history")}
                >
                  月別履歴を見る
                </button>
              </>
            ) : (
              <>
                <p>
                  履歴を確認したら、管理者に切り替えて「組織同期・模擬送信」で名簿の連携と送信を試せます。
                </p>
                <button
                  className="button button-secondary"
                  onClick={resetAccount}
                >
                  社員選択に戻る
                </button>
              </>
            )}
          </section>
        )}
    </>
  );
}
