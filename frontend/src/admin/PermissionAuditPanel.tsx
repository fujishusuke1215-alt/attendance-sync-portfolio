import { useState } from "react";
import { dateLabel, timeLabel, tokyoDate } from "../calendar";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { useResource } from "../useResource";
import { adminApi, type AuditPage } from "./permissionApi";

type Props = { employee: Employee; resetAccount: () => void };

const actions: Record<string, string> = {
  permissions_read: "権限設定の閲覧",
  audit_read: "監査記録の閲覧",
  administrator_grant: "管理者権限の付与",
  administrator_revoke: "管理者権限の解除",
  event_organizer_grant: "イベント担当者権限の付与",
  event_organizer_revoke: "イベント担当者権限の解除",
  view_grant: "部署の閲覧範囲の付与",
  view_revoke: "部署の閲覧範囲の解除",
  recovery_grant: "開発環境での管理者権限の復旧",
  employee_deactivated: "社員の無効化",
  employee_reactivated: "社員の再有効化",
  sync_scope_grant: "名簿の取り込みによる閲覧範囲の追加",
  sync_scope_revoke: "名簿の取り込みによる閲覧範囲の解除",
  organization_sync: "社員名簿の取り込み",
};

const outcomes: Record<string, string> = {
  changed: "変更済み",
  denied: "権限不足で拒否",
  blocked: "最後の管理者のため拒否",
};

export function PermissionAuditPanel({ employee, resetAccount }: Props) {
  const [before, setBefore] = useState<string>();
  return (
    <AuditResults
      key={before ?? "latest"}
      employee={employee}
      resetAccount={resetAccount}
      before={before}
      go={setBefore}
    />
  );
}

function AuditResults({
  employee,
  resetAccount,
  before,
  go,
}: Props & {
  before?: string;
  go: (before?: string) => void;
}) {
  const query = before ? "?" + new URLSearchParams({ before }) : "";
  const { resource, retry } = useResource<AuditPage>(
    adminApi + "/permission-audit" + query,
    employee,
  );
  return (
    <div className="permission-content">
      <h2>監査記録</h2>
      <div className="permission-actions">
        <button
          className="button button-secondary"
          onClick={() => (before ? go() : retry())}
        >
          最新の記録
        </button>
        {resource.kind === "success" && resource.value.nextBefore && (
          <button
            className="button button-secondary"
            onClick={() => go(resource.value.nextBefore ?? undefined)}
          >
            以前の記録
          </button>
        )}
      </div>
      {resource.kind === "loading" && (
        <p role="status">監査記録を取得しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      {resource.kind === "success" &&
        (resource.value.entries.length === 0 ? (
          <p>監査記録はありません。</p>
        ) : (
          <ul className="audit-entries" aria-label="権限操作の記録">
            {resource.value.entries.map((entry) => (
              <li key={entry.id}>
                <div className="audit-heading">
                  <strong>{actions[entry.action] ?? entry.action}</strong>
                  <span className="tag tag-quiet">
                    {outcomes[entry.outcome] ?? entry.outcome}
                  </span>
                </div>
                <time dateTime={entry.occurredAt}>
                  {dateLabel(tokyoDate(new Date(entry.occurredAt)))}{" "}
                  {timeLabel(entry.occurredAt)} JST
                </time>
                <dl>
                  <div>
                    <dt>操作者</dt>
                    <dd>
                      {entry.actorName ?? entry.actorId ?? "開発環境の担当者"}
                    </dd>
                  </div>
                  <div>
                    <dt>対象社員</dt>
                    <dd>
                      {entry.targetEmployeeName ??
                        entry.targetEmployeeId ??
                        "—"}
                    </dd>
                  </div>
                  {entry.departmentId && (
                    <div>
                      <dt>対象部署</dt>
                      <dd>{entry.departmentName ?? entry.departmentId}</dd>
                    </div>
                  )}
                </dl>
              </li>
            ))}
          </ul>
        ))}
    </div>
  );
}
