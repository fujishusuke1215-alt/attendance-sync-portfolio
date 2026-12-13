import { useEffect, useRef, useState } from "react";
import { ApiError, employeeResponse, errorCode } from "../api";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";

export function EventCsvDownload({
  path,
  label,
  employee,
  resetAccount,
  onAccessDenied,
}: {
  path: string;
  label: string;
  employee: Employee;
  resetAccount: () => void;
  onAccessDenied: () => void;
}) {
  const pending = useRef<AbortController | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  useEffect(() => () => pending.current?.abort(), []);

  async function download() {
    if (pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true);
    setError(undefined);

    try {
      const response = await employeeResponse(path, employee, {
        signal: controller.signal,
      });
      const disposition = response.headers.get("content-disposition");
      const filename = disposition?.match(
        /^attachment;\s*filename="([a-z0-9-]+\.csv)"$/i,
      )?.[1];
      if (
        !filename ||
        !/^text\/csv\b/i.test(response.headers.get("content-type") ?? "")
      ) {
        throw new ApiError("csv_download_failed");
      }
      const blob = await response.blob();
      if (controller.signal.aborted) return;
      const url = URL.createObjectURL(blob);
      const link = document.createElement("a");
      link.href = url;
      link.download = filename;
      document.body.append(link);
      try {
        link.click();
      } finally {
        link.remove();
        window.setTimeout(() => URL.revokeObjectURL(url), 1000);
      }
    } catch (cause) {
      if (!controller.signal.aborted) {
        const code = errorCode(cause);
        if (code === "access_denied") onAccessDenied();
        else setError(code);
      }
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  return (
    <>
      <button
        type="button"
        className="button button-secondary"
        disabled={busy}
        onClick={() => void download()}
      >
        {busy ? "CSVを取得中…" : label}
      </button>
      {error && (
        <Failure
          code={error}
          retry={() => void download()}
          resetAccount={resetAccount}
        />
      )}
    </>
  );
}
