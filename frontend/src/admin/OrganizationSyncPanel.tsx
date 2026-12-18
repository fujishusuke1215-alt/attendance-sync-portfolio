import { useState } from "react";
import { employeeApi, errorCode, post } from "../api";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { adminApi } from "./permissionApi";

type Result = {
  outcome: "completed";
  employeesProcessed: number;
  departmentsProcessed: number;
  employeesDeactivated: number;
  employeesReactivated: number;
  affiliationsAdded: number;
  affiliationsRemoved: number;
  automaticScopesGranted: number;
  automaticScopesRevoked: number;
  externalIdentitiesLinked: number;
  duplicateCheckInsMerged: number;
};

type Props = {
  employee: Employee;
  resetAccount: () => void;
  permissionsChanged: (selfRevoked: boolean) => void;
};

export function OrganizationSyncPanel({
  employee,
  resetAccount,
  permissionsChanged,
}: Props) {
  const [result, setResult] = useState<Result>();
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  async function synchronize() {
    if (busy) return;
    setBusy(true);
    setError(undefined);
    setResult(undefined);
    try {
      const response = await employeeApi<Result>(
        adminApi + "/organization-sync",
        employee,
        post({}),
      );
      setResult(response.value);
    } catch (failure: unknown) {
      const code = errorCode(failure);
      setError(code);
      if (code === "access_denied") permissionsChanged(false);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="permission-content">
      <h2>社員名簿の取り込み</h2>
      <p>
        ここでは架空の社員と部署の名簿を取り込みます。実際のZACには接続しません。
      </p>
      <p>
        社員と部署の情報を更新し、役職と所属に応じて閲覧できる部署を決めます。役職だけで管理者やイベント担当者になることはありません。
      </p>
      <button
        className="button"
        disabled={busy}
        onClick={() => void synchronize()}
      >
        {busy ? "取り込み中…" : "社員名簿を取り込む"}
      </button>
      {result && (
        <div
          className="notice"
          role="status"
          aria-label="社員名簿の取り込み結果"
        >
          <strong>社員名簿を取り込みました。</strong>
          <ul>
            <li>社員: {result.employeesProcessed}人を処理</li>
            <li>部署: {result.departmentsProcessed}件を処理</li>
            <li>無効化: {result.employeesDeactivated}人</li>
            <li>再有効化: {result.employeesReactivated}人</li>
            <li>所属の追加: {result.affiliationsAdded}件</li>
            <li>所属の解除: {result.affiliationsRemoved}件</li>
            <li>自動閲覧範囲の追加: {result.automaticScopesGranted}件</li>
            <li>自動閲覧範囲の解除: {result.automaticScopesRevoked}件</li>
            <li>
              社員番号と結び付けたアカウント: {result.externalIdentitiesLinked}
              件
            </li>
            <li>同日打刻の統合: {result.duplicateCheckInsMerged}件</li>
          </ul>
        </div>
      )}
      {error && (
        <Failure
          code={error}
          retry={() => void synchronize()}
          resetAccount={resetAccount}
        />
      )}
    </div>
  );
}
