import { useState } from "react";
import type { ComponentProps } from "react";
import { PermissionAssignments } from "./PermissionAssignments";
import { PermissionAuditPanel } from "./PermissionAuditPanel";
import { OrganizationSyncPanel } from "./OrganizationSyncPanel";

type Props = ComponentProps<typeof PermissionAssignments>;

export function PermissionPanel(props: Props & { publicDemo?: boolean }) {
  const [section, setSection] = useState<"assignments" | "audit" | "sync">(
    "assignments",
  );
  return (
    <section className="card permission-card">
      <h1>権限管理</h1>
      <p className="section-help">
        社員ごとに、管理者の操作、イベントの出欠確認、部署の出勤状況の閲覧を別々に設定できます。
      </p>
      <nav className="permission-actions" aria-label="権限管理メニュー">
        <button
          className="button button-secondary"
          aria-pressed={section === "assignments"}
          onClick={() => setSection("assignments")}
        >
          権限の設定
        </button>
        <button
          className="button button-secondary"
          aria-pressed={section === "audit"}
          onClick={() => setSection("audit")}
        >
          監査記録
        </button>
        {!props.publicDemo && (
          <button
            className="button button-secondary"
            aria-pressed={section === "sync"}
            onClick={() => setSection("sync")}
          >
            社員名簿の取り込み
          </button>
        )}
      </nav>
      {section === "audit" ? (
        <>
          {props.publicDemo && (
            <p className="notice notice-quiet" role="note">
              操作の記録には、デモ用に用意した見本も含まれます。
            </p>
          )}
          <PermissionAuditPanel
            employee={props.employee}
            resetAccount={props.resetAccount}
          />
        </>
      ) : section === "sync" && !props.publicDemo ? (
        <OrganizationSyncPanel {...props} />
      ) : (
        <PermissionAssignments {...props} />
      )}
    </section>
  );
}
