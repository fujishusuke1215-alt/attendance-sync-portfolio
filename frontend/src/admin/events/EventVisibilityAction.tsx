import { useRef, useState } from "react";
import { employeeApi, errorCode } from "../../api";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { visibilityPath, type VisibilityTarget } from "./eventApi";

export function EventVisibilityAction({
  target,
  hide,
  employee,
  resetAccount,
  onChange,
}: {
  target: VisibilityTarget;
  hide: boolean;
  employee: Employee;
  resetAccount: () => void;
  onChange: (changed: boolean) => void;
}) {
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<string>();
  const submitting = useRef(false);

  async function applyChange() {
    if (submitting.current) return;
    submitting.current = true;
    setBusy(true);
    setFailure(undefined);
    try {
      const { value } = await employeeApi<{ changed: boolean }>(
        visibilityPath(target, hide),
        employee,
        { method: "POST" },
      );
      onChange(value.changed);
    } catch (cause) {
      setFailure(errorCode(cause));
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  if (!confirm)
    return (
      <button
        className="text-button"
        type="button"
        onClick={() => setConfirm(true)}
      >
        {target.kind === "series"
          ? hide
            ? "シリーズを非表示にする"
            : "シリーズを復元する"
          : hide
            ? "非表示にする"
            : "復元する"}
      </button>
    );

  return (
    <div
      className="notice event-visibility-confirmation"
      role="group"
      aria-label={hide ? "非表示の確認" : "復元の確認"}
    >
      <strong>
        {target.kind === "occurrence" && `第${target.occurrenceNumber}回 `}
        {target.name}
      </strong>
      <p>
        {target.kind === "series"
          ? hide
            ? "配下の開催回が一覧から消え、発行済みのイベントQRが失効します。出欠記録は全日程CSVに残ります。"
            : "個別に非表示にしていない開催回が通常一覧に戻ります。非表示にする前のQRは失効したままです。"
          : hide
            ? "掲示したイベントQRは使えなくなります。出欠記録は全日程CSVに残ります。"
            : "通常一覧に戻します。非表示にする前のQRは失効したままです。"}
      </p>
      {failure && <Failure code={failure} resetAccount={resetAccount} />}
      <div className="permission-actions">
        <button
          className="button"
          type="button"
          disabled={busy || failure === "event_series_hidden"}
          onClick={() => void applyChange()}
        >
          {hide ? "非表示を確定" : "復元を確定"}
        </button>
        <button
          className="button button-secondary"
          type="button"
          disabled={busy}
          onClick={() => {
            setConfirm(false);
            setFailure(undefined);
          }}
        >
          キャンセル
        </button>
      </div>
    </div>
  );
}
