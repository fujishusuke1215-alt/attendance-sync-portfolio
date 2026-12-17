import { useEffect, useRef, useState } from "react";
import { ApiError, errorCode } from "../../api";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { downloadImage, readCurrentQr } from "./qrPrintApi";

export function QrImageDownload({
  path,
  employee,
  resetAccount,
  refresh,
  prefix,
  revision,
}: {
  path: string;
  employee: Employee;
  resetAccount: () => void;
  refresh: () => void;
  prefix: string;
  revision: string;
}) {
  const pending = useRef<AbortController | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  useEffect(() => () => pending.current?.abort(), []);

  async function save() {
    if (pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true);
    setError(undefined);
    try {
      const qr = await readCurrentQr(
        "image",
        path,
        employee,
        controller.signal,
      );
      if (qr.revision !== revision) throw new ApiError("qr_state_changed");
      if (!controller.signal.aborted)
        downloadImage(qr.image, prefix + qr.revision + ".png");
    } catch (cause) {
      if (!controller.signal.aborted) setError(errorCode(cause));
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  return (
    <>
      <button
        className="button button-secondary"
        type="button"
        disabled={busy}
        onClick={() => void save()}
      >
        QR画像をダウンロード
      </button>
      {error && (
        <Failure code={error} retry={refresh} resetAccount={resetAccount} />
      )}
    </>
  );
}
