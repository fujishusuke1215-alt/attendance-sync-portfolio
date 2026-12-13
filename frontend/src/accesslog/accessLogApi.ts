import { employeeApi } from "../api";
import type { Employee } from "../identity/demoAccounts";

export const accessLogHistoryPath = "/api/v1/admin/access-log-imports";
export const accessLogReconciliationPath = "/api/v1/access-log-reconciliation";
export const accessLogMaxUploadBytes = 20 * 1024 * 1024;

export interface AccessLogImport {
  id: string;
  periodStart: string;
  periodEnd: string;
  status: "active" | "superseded";
  sourceRowCount: number;
  importedEntryCount: number;
  unresolvedCardCount: number;
  parseErrorCount: number;
  uploadedByEmployeeId: string;
  uploadedByName: string;
  uploadedAt: string;
}

export type ReconciliationStatus =
  | "check_in_without_entry"
  | "entry_without_check_in"
  | "check_in_before_entry"
  | "consistent";

export interface ReconciliationRow {
  employeeId: string;
  displayName: string;
  departments: string[];
  date: string;
  checkedAt: string | null;
  firstEntryAt: string | null;
  status: ReconciliationStatus;
}

export interface AccessLogReconciliation {
  from: string;
  to: string;
  coveredPeriods: { periodStart: string; periodEnd: string }[];
  rows: ReconciliationRow[];
}

export function listAccessLogImports(employee: Employee, signal?: AbortSignal) {
  return employeeApi<AccessLogImport[]>(accessLogHistoryPath, employee, {
    signal,
  }).then(({ value }) => value);
}

export function uploadAccessLog(
  employee: Employee,
  file: File,
  signal?: AbortSignal,
) {
  return employeeApi<AccessLogImport>(accessLogHistoryPath, employee, {
    method: "POST",
    headers: { "Content-Type": "text/csv" },
    body: file,
    signal,
  }).then(({ value }) => value);
}

export function reconcileAccessLogs(
  employee: Employee,
  from: string,
  to: string,
  signal?: AbortSignal,
) {
  const query = new URLSearchParams({ from, to });
  return employeeApi<AccessLogReconciliation>(
    accessLogReconciliationPath + "?" + query,
    employee,
    { signal },
  ).then(({ value }) => value);
}
