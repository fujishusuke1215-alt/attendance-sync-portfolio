import { useRef, useState, type FormEvent } from "react";
import { employeeApi, errorCode } from "../../api";
import { tokyoDate } from "../../calendar";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { editEventPath, type EventEditTarget } from "./eventApi";

const reloadCodes = new Set([
  "event_edit_conflict",
  "event_occurrence_hidden",
  "event_series_hidden",
  "event_occurrence_not_found",
  "event_series_not_found",
  "event_edit_start_locked",
  "event_edit_end_shortened",
  "event_edit_period_ended",
  "event_edit_past_date",
]);

export function EventEditForm({
  target,
  employee,
  resetAccount,
  onSaved,
  onReload,
  onCancel,
}: {
  target: EventEditTarget;
  employee: Employee;
  resetAccount: () => void;
  onSaved: () => void;
  onReload: () => void;
  onCancel: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<string>();
  const submitting = useRef(false);
  const occurrence = target.kind === "occurrence" ? target : null;
  const heading = occurrence ? "開催回の編集" : "シリーズ名の編集";
  const today = tokyoDate();
  const needsReload = failure !== undefined && reloadCodes.has(failure);

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting.current) return;
    submitting.current = true;
    setBusy(true);
    setFailure(undefined);
    const data = new FormData(event.currentTarget);
    const dates = occurrence
      ? {
          startDate: data.get("startDate") ?? occurrence.startDate,
          endDate: data.get("endDate") ?? occurrence.endDate,
        }
      : {};
    try {
      await employeeApi(editEventPath(target), employee, {
        method: "PUT",
        body: JSON.stringify({
          name: data.get("name"),
          expectedRevision: target.editRevision,
          ...dates,
        }),
      });
      onSaved();
    } catch (cause) {
      setFailure(errorCode(cause));
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  return (
    <form
      className="event-form event-edit"
      aria-label={heading}
      onSubmit={(event) => void save(event)}
    >
      <fieldset disabled={busy}>
        <legend>{heading}</legend>
        <label>
          {occurrence ? "開催回名" : "シリーズ名"}
          <input name="name" defaultValue={target.name} required />
        </label>
        {occurrence && (
          <>
            <div className="event-date-fields">
              <label>
                開始日
                <input
                  name="startDate"
                  type="date"
                  defaultValue={occurrence.startDate}
                  min={occurrence.state === "upcoming" ? today : undefined}
                  disabled={occurrence.state !== "upcoming"}
                  required
                />
              </label>
              <label>
                終了日
                <input
                  name="endDate"
                  type="date"
                  defaultValue={occurrence.endDate}
                  min={
                    occurrence.state === "in_progress"
                      ? occurrence.endDate
                      : today
                  }
                  disabled={occurrence.state === "ended"}
                  required
                />
              </label>
            </div>
            {occurrence.state === "in_progress" && (
              <p className="event-date-help">
                開催期間中は終了日の延長ができます。
              </p>
            )}
            {occurrence.state === "ended" && (
              <p className="event-date-help">
                終了した開催回は名前を修正できます。
              </p>
            )}
          </>
        )}
        {failure && <Failure code={failure} resetAccount={resetAccount} />}
        <div className="permission-actions">
          <button className="button" type="submit" disabled={needsReload}>
            変更を保存
          </button>
          {needsReload && (
            <button className="text-button" type="button" onClick={onReload}>
              最新の一覧を読み込む
            </button>
          )}
          <button
            className="button button-secondary"
            type="button"
            onClick={onCancel}
          >
            キャンセル
          </button>
        </div>
      </fieldset>
    </form>
  );
}
