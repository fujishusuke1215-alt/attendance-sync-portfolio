import { useCallback, useEffect, useRef, useState } from "react";
import {
  ApiError,
  employeeResponse,
  errorCode,
  isWriteUnconfirmed,
} from "../api";
import { tokyoDate } from "../calendar";
import type { Employee } from "../identity/demoAccounts";
import {
  accessLogMaxUploadBytes,
  listAccessLogImports,
  reconcileAccessLogs,
  uploadAccessLog,
  type AccessLogImport,
  type AccessLogReconciliation,
} from "./accessLogApi";

type Range = Pick<AccessLogReconciliation, "from" | "to">;
type RequestState<T> =
  | { kind: "loading" }
  | { kind: "success"; value: T }
  | { kind: "error"; code: string };

function initialRange(imports: readonly AccessLogImport[] = []): Range {
  const latest = imports
    .filter((item) => item.status === "active")
    .sort((a, b) => b.periodEnd.localeCompare(a.periodEnd))[0];
  if (latest) return { from: latest.periodStart, to: latest.periodEnd };
  const to = tokyoDate();
  const end = Date.parse(`${to}T00:00:00Z`);
  return {
    from: new Date(end - 13 * 86_400_000).toISOString().slice(0, 10),
    to,
  };
}

function rangeError({ from, to }: Range) {
  if (!from || !to) return "開始日と終了日を入力してください。";
  if (from > to) return "開始日は終了日以前にしてください。";
  const days =
    (Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) /
      86_400_000 +
    1;
  return days > 62 ? "照合できる期間は最大62日です。" : null;
}

export function useAccessLogs(
  employee: Employee,
  canView: boolean,
  canImport: boolean,
  onAccessDenied: () => void,
) {
  const [range, setRange] = useState(() => initialRange());
  const [history, setHistory] = useState<RequestState<AccessLogImport[]>>({
    kind: "loading",
  });
  const [comparison, setComparison] = useState<
    RequestState<AccessLogReconciliation> | { kind: "invalid"; message: string }
  >();
  const [upload, setUpload] = useState<RequestState<AccessLogImport>>();
  const [download, setDownload] = useState<RequestState<void>>();
  const rangeChosen = useRef(false);
  const historyRequest = useRef<AbortController | null>(null);
  const comparisonRequest = useRef<AbortController | null>(null);
  const uploadRequest = useRef<AbortController | null>(null);
  const downloadRequest = useRef<AbortController | null>(null);

  const cancelRequests = useCallback(() => {
    historyRequest.current?.abort();
    comparisonRequest.current?.abort();
    uploadRequest.current?.abort();
    downloadRequest.current?.abort();
  }, []);

  const denied = useCallback(
    (code: string) => {
      if (code !== "access_denied" && code !== "access_scope_required")
        return false;
      cancelRequests();
      setHistory({ kind: "loading" });
      setComparison(undefined);
      setUpload(undefined);
      setDownload(undefined);
      onAccessDenied();
      return true;
    },
    [cancelRequests, onAccessDenied],
  );

  const reconcile = useCallback(
    async (selected: Range) => {
      comparisonRequest.current?.abort();
      const invalid = rangeError(selected);
      if (invalid) {
        setComparison({ kind: "invalid", message: invalid });
        return;
      }
      const controller = new AbortController();
      comparisonRequest.current = controller;
      const { signal } = controller;
      setComparison({ kind: "loading" });
      const { from, to } = selected;
      try {
        const value = await reconcileAccessLogs(employee, from, to, signal);
        if (signal.aborted) return;
        if (value.from !== from || value.to !== to)
          throw new ApiError("invalid_access_log_range");
        setComparison({ kind: "success", value });
      } catch (error) {
        const code = errorCode(error);
        if (!signal.aborted && !denied(code))
          setComparison({ kind: "error", code });
      }
    },
    [employee, denied],
  );

  const refreshHistory = useCallback(
    async (initial = false) => {
      historyRequest.current?.abort();
      const controller = new AbortController();
      historyRequest.current = controller;
      const { signal } = controller;
      setHistory({ kind: "loading" });
      let items: AccessLogImport[] = [];
      try {
        items = await listAccessLogImports(employee, signal);
        if (signal.aborted) return;
        setHistory({ kind: "success", value: items });
      } catch (error) {
        const code = errorCode(error);
        if (signal.aborted || denied(code)) return;
        setHistory({ kind: "error", code });
      }
      // Only a first load may suggest a period, and only before the user chooses one.
      if (initial && canView && !rangeChosen.current) {
        const selected = initialRange(items);
        setRange(selected);
        void reconcile(selected);
      }
    },
    [employee, canView, denied, reconcile],
  );

  useEffect(() => {
    if (canImport) void refreshHistory(true);
    else if (canView) {
      const selected = initialRange();
      setRange(selected);
      void reconcile(selected);
    }
    return cancelRequests;
  }, [canImport, canView, refreshHistory, reconcile, cancelRequests]);

  function editRange(value: Range) {
    rangeChosen.current = true;
    comparisonRequest.current?.abort();
    setRange(value);
    setComparison(undefined);
  }

  function submitRange() {
    rangeChosen.current = true;
    void reconcile(range);
  }

  async function importCsv(file: File) {
    if (uploadRequest.current) return false;
    if (file.size > accessLogMaxUploadBytes) {
      setUpload({ kind: "error", code: "access_log_too_large" });
      return false;
    }
    const controller = new AbortController();
    uploadRequest.current = controller;
    const { signal } = controller;
    setUpload({ kind: "loading" });
    try {
      const value = await uploadAccessLog(employee, file, signal);
      if (signal.aborted) return false;
      setUpload({ kind: "success", value });
      void refreshHistory();
      if (canView) {
        const selected = { from: value.periodStart, to: value.periodEnd };
        setRange(selected);
        void reconcile(selected);
      }
      return true;
    } catch (error) {
      const code = errorCode(error);
      if (signal.aborted || denied(code)) return false;
      if (isWriteUnconfirmed(code)) {
        comparisonRequest.current?.abort();
        setComparison(undefined);
        setUpload({ kind: "error", code: "import_unconfirmed" });
        void refreshHistory();
        return true;
      }
      setUpload({ kind: "error", code });
      return false;
    } finally {
      uploadRequest.current = null;
    }
  }

  async function downloadFictionalCsv() {
    if (downloadRequest.current) return;
    const controller = new AbortController();
    downloadRequest.current = controller;
    const { signal } = controller;
    setDownload({ kind: "loading" });
    try {
      const response = await employeeResponse(
        "/api/v1/admin/demo/access-log-csv",
        employee,
        { signal },
      );
      const blob = await response.blob();
      if (signal.aborted) return;
      const url = URL.createObjectURL(blob);
      const link = document.createElement("a");
      link.href = url;
      link.download = "fictional-access.csv";
      link.click();
      URL.revokeObjectURL(url);
      setDownload(undefined);
    } catch (error) {
      const code = errorCode(error);
      if (!signal.aborted && !denied(code))
        setDownload({
          kind: "error",
          code:
            error instanceof ApiError && error.status === 404
              ? "demo_csv_missing"
              : code,
        });
    } finally {
      downloadRequest.current = null;
    }
  }

  return {
    range,
    editRange,
    submitRange,
    comparison,
    history,
    refreshHistory: () => void refreshHistory(),
    upload,
    importCsv,
    clearUpload: () => setUpload(undefined),
    download,
    downloadFictionalCsv,
  };
}
