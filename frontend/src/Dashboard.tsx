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
import { Icon } from "./Icon";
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
  ["demo-delivery", "ZAC連携"],
  ["access-logs", "入館照合"],
] as const;

type View = (typeof menu)[number][0];

export function Dashboard({
  employee,
  managementEnabled,
  officeRevision,
  publicDemo,
  switchDemoEmployee,
  initialView = "today",
  feedback,
  resetAccount,
  retryPunch,
}: {
  employee: Employee;
  managementEnabled: boolean;
  officeRevision: number;
  publicDemo: boolean;
  switchDemoEmployee?: (employee: "admin" | "pending") => void;
  initialView?: View;
  feedback?: QrFeedback;
  resetAccount: () => void;
  retryPunch: () => void;
}) {
  const [view, setView] = useState<View>(initialView);
  const [selfRevoked, setSelfRevoked] = useState(false);
  const [eventAccessCheckedAgain, setEventAccessCheckedAgain] = useState(false);
  const {
    resource: profile,
    retry: refreshProfile,
    refreshing,
  } = useResource<EmployeeProfile>("/api/v1/me", employee);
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
  const officeReceipt =
    feedback?.scope === "office" &&
    (feedback.kind === "created" || feedback.kind === "existing")
      ? feedback.record
      : undefined;
  const receipt =
    officeReceipt?.checkedAt ??
    (feedback?.kind === "error" ? feedback.code : "initial");
  const stamp = officeRevision + ":" + receipt;

  const account = { employee, resetAccount };
  const demoHandoff =
    profile.kind === "success" &&
    publicDemo &&
    employee === "pending" &&
    profile.value.zacStatus === "pending" &&
    officeReceipt &&
    (activeView === "today" ||
      (activeView === "history" && month === officeReceipt.date.slice(0, 7)));

  function renderPanel() {
    // Refreshing the same administrator's grants must not discard the editor's result.
    const keepEditor = activeView === "permissions" && refreshing;
    if (!available[activeView] && !keepEditor) {
      return (
        <p role="status" className="loading">
          利用できる機能を確認しています。
        </p>
      );
    }
    switch (activeView) {
      case "attendance":
        return (
          <AttendanceWorkspace
            {...account}
            canViewTeam={canViewTeam}
            canViewEvents={canViewEvents}
            onEventAccessDenied={eventAccessDenied}
          />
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
          <DemoDeliveryPanel
            {...account}
            onAccessDenied={refreshProfile}
            viewNewHireHistory={
              switchDemoEmployee
                ? () => switchDemoEmployee("pending")
                : undefined
            }
          />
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
        <p className="roster-status" role="status">
          <Icon name="info" />
          <span>
            社員名簿との照合が済むまでは、出社打刻と自分の履歴だけを利用できます。
          </span>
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
          入館記録の取り込み権限または照合結果の閲覧範囲が変わりました。メニューから操作を選び直してください。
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
      {profile.kind === "success" && view === "demo-delivery" && !canManage && (
        <p className="notice" role="alert">
          この社員には管理者権限がありません。ZACとの連携を試すには、別の管理者を選んでください。
        </p>
      )}
      {renderPanel()}
      {publicDemo &&
        employee === "pending" &&
        activeView === "history" &&
        profile.kind === "success" &&
        profile.value.zacStatus === "linked" && (
          <p role="status" className="notice notice-success linked-summary">
            社員名簿と照合できました。名簿に載る前の打刻も、最初に記録した時刻のまま残っています。
          </p>
        )}
      {demoHandoff && (
        <section className="demo-next-step" aria-label="次の体験">
          {activeView === "today" ? (
            <>
              <div>
                <h2>打刻した時刻を確認しましょう</h2>
                <p>名簿に載る前の打刻も履歴に残ります。</p>
              </div>
              <button className="button" onClick={() => setView("history")}>
                月別履歴を見る
                <Icon name="arrow" />
              </button>
            </>
          ) : (
            <>
              <div>
                <h2>この打刻はいつZACに届く？</h2>
                <p>
                  管理者の画面で、社員名簿を取り込む前と後の違いを確認できます。
                </p>
              </div>
              <div className="permission-actions">
                <button
                  className="button"
                  disabled={!switchDemoEmployee}
                  onClick={() => switchDemoEmployee?.("admin")}
                >
                  管理者に切り替える
                  <Icon name="arrow" />
                </button>
                <button className="text-button" onClick={resetAccount}>
                  社員選択に戻る
                </button>
              </div>
            </>
          )}
        </section>
      )}
    </>
  );
}
