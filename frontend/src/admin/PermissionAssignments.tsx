import { useRef, useState } from "react";
import { employeeApi, errorCode } from "../api";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { useResource } from "../useResource";
import {
  adminApi,
  permissionPath,
  type Department,
  type Directory,
  type PermissionTarget,
} from "./permissionApi";

type Pending = {
  targetId: string;
  permission: PermissionTarget;
  grant: boolean;
  description: string;
};

type Props = {
  employee: Employee;
  resetAccount: () => void;
  permissionsChanged: (selfRevoked: boolean) => void;
};

function departmentLabels(departments: Department[]) {
  const byId = new Map(
    departments.map((department) => [department.id, department]),
  );
  return new Map(
    departments.map((department) => {
      const names = [department.displayName];
      const seen = new Set([department.id]);
      let parent = department.parentId;
      while (parent && !seen.has(parent)) {
        const ancestor = byId.get(parent);
        if (!ancestor) break;
        names.unshift(ancestor.displayName);
        seen.add(parent);
        parent = ancestor.parentId;
      }
      const suffix = department.active ? "" : "（無効・解除のみ）";
      return [department.id, names.join(" / ") + suffix];
    }),
  );
}

export function PermissionAssignments({
  employee,
  resetAccount,
  permissionsChanged,
}: Props) {
  const { resource, retry } = useResource<Directory>(
    adminApi + "/permissions",
    employee,
  );
  const [selected, setSelected] = useState("");
  const [department, setDepartment] = useState("");
  const [pending, setPending] = useState<Pending>();
  const [busy, setBusy] = useState(false);
  const changing = useRef(false);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState("");

  if (resource.kind === "loading")
    return <p role="status">権限の設定を取得しています。</p>;
  if (resource.kind === "error")
    return (
      <Failure code={resource.code} retry={retry} resetAccount={resetAccount} />
    );
  const { actorId, employees, departments } = resource.value;
  const target = employees.find(({ id }) => id === selected);
  const labels = departmentLabels(departments);

  function prepare(permission: PermissionTarget, grant: boolean) {
    if (!target) return;
    const name =
      permission.kind === "view-grants"
        ? labels.get(permission.departmentId) + "の閲覧範囲"
        : permission.kind === "event-organizer"
          ? "イベント担当者権限"
          : "管理者権限";
    setPending({
      targetId: target.id,
      permission,
      grant,
      description:
        target.displayName + "の「" + name + "」を" + (grant ? "付与" : "解除"),
    });
    setNotice("");
    setError(undefined);
  }

  async function confirm(change: Pending) {
    if (changing.current) return;
    changing.current = true;
    setBusy(true);
    try {
      const { value } = await employeeApi<{ changed: boolean }>(
        permissionPath(change.targetId, change.permission),
        employee,
        {
          method: change.grant ? "PUT" : "DELETE",
        },
      );
      const selfRevoked =
        change.permission.kind === "administrator" &&
        !change.grant &&
        change.targetId === actorId;
      setNotice(
        value.changed ? change.description + "しました。" : "設定済みです。",
      );
      setPending(undefined);
      if (!selfRevoked) retry();
      permissionsChanged(selfRevoked);
    } catch (error: unknown) {
      setPending(undefined);
      const code = errorCode(error);
      setError(code);
      if (code === "access_denied") permissionsChanged(false);
    } finally {
      changing.current = false;
      setBusy(false);
    }
  }

  const manualGrants = new Set(target?.departmentGrants);
  const options = departments
    .filter(({ id, active }) => active || manualGrants.has(id))
    .map(({ id }) => ({ id, label: labels.get(id) ?? id }))
    .sort((a, b) => a.label.localeCompare(b.label, "ja"));
  const chosenDepartment = options.find(({ id }) => id === department);
  const hasGrant = manualGrants.has(department);
  return (
    <div className="permission-content">
      <label>
        対象の社員
        <select
          value={selected}
          disabled={Boolean(pending)}
          onChange={(event) => {
            setSelected(event.target.value);
            setDepartment("");
            setError(undefined);
            setNotice("");
          }}
        >
          <option value="">社員を選ぶ</option>
          {employees.map(({ id, displayName }) => (
            <option key={id} value={id}>
              {displayName}
              {id === actorId ? "（自分）" : ""}
            </option>
          ))}
        </select>
      </label>
      {target && (
        <>
          <div className="permission-setting">
            <div>
              <h2>管理者権限</h2>
              <p>{target.administrator ? "付与済み" : "未付与"}</p>
            </div>
            <button
              className="button button-secondary"
              disabled={Boolean(pending)}
              onClick={() =>
                prepare({ kind: "administrator" }, !target.administrator)
              }
            >
              管理者権限を{target.administrator ? "解除" : "付与"}
            </button>
          </div>
          <div className="permission-setting">
            <div>
              <h2>イベント担当者権限</h2>
              <p>{target.eventOrganizer ? "付与済み" : "未付与"}</p>
              <p>
                「出欠管理」で全社のイベント出席を確認し、出欠をCSVで保存できます。
              </p>
            </div>
            <button
              className="button button-secondary"
              disabled={Boolean(pending)}
              onClick={() =>
                prepare({ kind: "event-organizer" }, !target.eventOrganizer)
              }
            >
              イベント担当者権限を{target.eventOrganizer ? "解除" : "付与"}
            </button>
          </div>
          <div className="permission-setting">
            <div>
              <h2>部署の閲覧範囲</h2>
              <p>
                選んだ部署とその下の組織に所属する社員の出勤状況と入館照合の結果を確認できます。
              </p>
              {target.departmentGrants.length > 0 ? (
                <ul>
                  {target.departmentGrants.map((id) => (
                    <li key={id}>{labels.get(id) ?? id}</li>
                  ))}
                </ul>
              ) : (
                <p>手動で追加した部署はありません。</p>
              )}
              <h3>役職に応じて閲覧できる部署</h3>
              <p>
                社員名簿を取り込むと、役職と所属に合わせて自動で更新されます。
              </p>
              {target.organizationDepartmentGrants.length > 0 ? (
                <ul>
                  {target.organizationDepartmentGrants.map((id) => (
                    <li key={id}>{labels.get(id) ?? id}（自動）</li>
                  ))}
                </ul>
              ) : (
                <p>役職によって閲覧できる部署はありません。</p>
              )}
              <label>
                対象の部署
                <select
                  value={chosenDepartment?.id ?? ""}
                  disabled={Boolean(pending)}
                  onChange={(event) => setDepartment(event.target.value)}
                >
                  <option value="">部署を選ぶ</option>
                  {options.map(({ id, label }) => (
                    <option key={id} value={id}>
                      {label}
                    </option>
                  ))}
                </select>
              </label>
            </div>
            <button
              className="button button-secondary"
              disabled={!chosenDepartment || Boolean(pending)}
              onClick={() =>
                prepare(
                  { kind: "view-grants", departmentId: department },
                  !hasGrant,
                )
              }
            >
              閲覧範囲を{hasGrant ? "解除" : "付与"}
            </button>
          </div>
        </>
      )}
      {pending && (
        <div className="notice" role="group" aria-label="変更内容の確認">
          <strong>{pending.description}しますか？</strong>
          {!pending.grant && pending.permission.kind === "view-grants" && (
            <p>ほかの部署や役職に基づく閲覧権限は変わりません。</p>
          )}
          <div className="permission-actions">
            <button
              className="button"
              disabled={busy}
              onClick={() => void confirm(pending)}
            >
              {busy ? "変更しています" : "変更を確定"}
            </button>
            <button
              className="button button-secondary"
              disabled={busy}
              onClick={() => setPending(undefined)}
            >
              キャンセル
            </button>
          </div>
        </div>
      )}
      {notice && <p role="status">{notice}</p>}
      {error && (
        <Failure code={error} retry={retry} resetAccount={resetAccount} />
      )}
    </div>
  );
}
