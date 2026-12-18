import { useRef, useState, type FormEvent } from "react";
import { employeeApi, errorCode, post } from "../../api";
import { tokyoDate } from "../../calendar";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import {
  addOccurrencePath,
  eventsPath,
  type EventInput,
  type Series,
} from "./eventApi";

type Props = {
  employee: Employee;
  target: Pick<Series, "id" | "name"> | null;
  onSuccess: () => void;
  resetAccount: () => void;
};

export function EventCreateForm({
  employee,
  target,
  onSuccess,
  resetAccount,
}: Props) {
  const [startDate, setStartDate] = useState(tokyoDate);
  const [busy, setBusy] = useState(false);
  const submitting = useRef(false);
  const [error, setError] = useState<string>();
  const nameLabel = target
    ? "開催回名"
    : "シリーズ名（第1回の名前にも使います）";

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting.current) return;
    const form = event.currentTarget;
    const data = new FormData(form);
    const endDate = String(data.get("endDate") ?? "");
    const input: EventInput = {
      name: String(data.get("name") ?? ""),
      startDate,
      ...(endDate ? { endDate } : {}),
    };
    submitting.current = true;
    setBusy(true);
    setError(undefined);
    try {
      await employeeApi(
        target ? addOccurrencePath(target.id) : eventsPath,
        employee,
        post(input),
      );
      form.reset();
      setStartDate(tokyoDate());
      onSuccess();
    } catch (cause) {
      setError(errorCode(cause));
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  return (
    <form
      className="event-form"
      aria-labelledby="event-create-title"
      onSubmit={(event) => void save(event)}
    >
      <h2 id="event-create-title">
        {target
          ? "「" + target.name + "」に開催回を追加"
          : "シリーズと第1回を作成"}
      </h2>
      <fieldset disabled={busy}>
        <label>
          {nameLabel}
          <input name="name" required />
        </label>
        <div className="event-date-fields">
          <label>
            開始日
            <input
              name="startDate"
              type="date"
              value={startDate}
              onChange={(event) => setStartDate(event.currentTarget.value)}
              required
            />
          </label>
          <label>
            終了日（任意）
            <input name="endDate" type="date" min={startDate || undefined} />
          </label>
        </div>
        <p className="event-date-help">
          日付は日本時間です。1日だけの開催なら終了日は空欄にできます。
        </p>
        <button
          className="button"
          type="submit"
          disabled={error === "event_series_hidden"}
        >
          {target ? "開催回を追加" : "シリーズを作成"}
        </button>
      </fieldset>
      {busy && <p role="status">保存しています。</p>}
      {error && <Failure code={error} resetAccount={resetAccount} />}
    </form>
  );
}
