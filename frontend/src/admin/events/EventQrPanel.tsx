import { useRef, useState } from "react";
import { employeeApi, errorCode, post } from "../../api";
import { dateLabel, timeLabel } from "../../calendar";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { useResource } from "../../useResource";
import { eventQrPath, type EventQrState } from "./eventQrApi";
import { QrImageDownload } from "../qrprint/QrImageDownload";
import { QrPrintPanel } from "../qrprint/QrPrintPanel";

export function EventQrPanel({
  occurrenceId,
  employee,
  resetAccount,
  close,
}: {
  occurrenceId: string;
  employee: Employee;
  resetAccount: () => void;
  close: () => void;
}) {
  const path = eventQrPath(occurrenceId);
  const { resource, retry } = useResource<EventQrState>(path, employee);
  const [pendingRevision, setPendingRevision] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");
  const [error, setError] = useState<string>();
  const submitting = useRef(false);
  const [printTarget, setPrintTarget] = useState<EventQrState["occurrence"]>();

  function refresh() {
    setError(undefined);
    setPendingRevision(undefined);
    retry();
  }

  async function change(revision?: string) {
    if (submitting.current) return;
    submitting.current = true;
    setBusy(true);
    setNotice("");
    try {
      const request = revision
        ? employeeApi(
            path + "/rotate",
            employee,
            post({ expectedRevision: revision }),
          )
        : employeeApi(path, employee, { method: "POST" });
      await request;
      setNotice(
        revision
          ? "QRを更新しました。この開催回の掲示を差し替えてください。"
          : "この開催回のQRを発行しました。",
      );
      refresh();
    } catch (cause) {
      setPendingRevision(undefined);
      setError(errorCode(cause));
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  const state = resource.kind === "success" ? resource.value : null;
  const current = state?.current;
  return (
    <section
      className="event-editor event-qr-panel"
      aria-labelledby="event-qr-title"
    >
      <h4 id="event-qr-title">開催回の掲示用QR</h4>
      {resource.kind === "loading" && (
        <p role="status">発行状態を確認しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={refresh}
          resetAccount={resetAccount}
        />
      )}
      {state && (
        <>
          <p>
            {state.occurrence.seriesName} ／{" "}
            <strong>{state.occurrence.name}</strong>
          </p>
          <p>
            {dateLabel(state.occurrence.startDate)} ～{" "}
            {dateLabel(state.occurrence.endDate)}（日本時間）
          </p>
          {!state.canModify && (
            <p>
              開催期間が終了しました。印刷設定は変更できません。発行済みQRの表示とQR画像のPNG保存はできます。
            </p>
          )}
          {current ? (
            <>
              <p>
                発行番号 {current.revision} ·{" "}
                <time dateTime={current.issuedAt}>
                  {timeLabel(current.issuedAt)}
                </time>
              </p>
              <img
                className="attendance-qr-image"
                src={current.image}
                alt={state.occurrence.name + "の掲示用イベントQR"}
                width={280}
                height={280}
              />
              <button
                className="button button-secondary"
                type="button"
                onClick={() => openQrForDemo(current.url, "a")}
              >
                ブラウザーで社員Aとして受付する
              </button>
              <div className="permission-actions">
                <QrImageDownload
                  path={path}
                  employee={employee}
                  resetAccount={resetAccount}
                  refresh={refresh}
                  prefix={`event-${state.occurrence.id}-qr-`}
                  revision={current.revision}
                />
                {state.canModify && (
                  <button
                    className="button button-secondary"
                    disabled={busy || !!error || pendingRevision !== undefined}
                    onClick={() => setPendingRevision(current.revision)}
                  >
                    イベントQRを更新
                  </button>
                )}
              </div>
            </>
          ) : (
            <>
              <p>この開催回のQRは未発行です。</p>
              {state.canModify && (
                <button
                  className="button"
                  disabled={busy || !!error}
                  onClick={() => void change()}
                >
                  イベントQRを初回発行
                </button>
              )}
            </>
          )}
          {state.canModify && (
            <button
              className="button button-secondary"
              aria-expanded={!!printTarget}
              onClick={() =>
                setPrintTarget(printTarget ? undefined : state.occurrence)
              }
            >
              {printTarget ? "印刷デザインを閉じる" : "印刷デザインを開く"}
            </button>
          )}
        </>
      )}
      {pendingRevision !== undefined && (
        <div className="notice" role="group" aria-label="イベントQR更新の確認">
          <strong>この開催回で現在掲示しているQRが使えなくなります。</strong>
          <p>更新後は、この開催回の掲示を新しいQRに差し替えてください。</p>
          <div className="permission-actions">
            <button
              className="button"
              disabled={busy}
              onClick={() => void change(pendingRevision)}
            >
              更新を確定
            </button>
            <button
              className="button button-secondary"
              disabled={busy}
              onClick={() => setPendingRevision(undefined)}
            >
              キャンセル
            </button>
          </div>
        </div>
      )}
      {notice && <p role="status">{notice}</p>}
      {error && (
        <Failure code={error} retry={refresh} resetAccount={resetAccount} />
      )}
      {printTarget && state?.canModify && (
        <QrPrintPanel
          path={path}
          label={`${printTarget.seriesName} ／ ${printTarget.name}（${dateLabel(printTarget.startDate)} ～ ${dateLabel(printTarget.endDate)}）`}
          prefix={`event-${occurrenceId}-qr-print-`}
          employee={employee}
          resetAccount={resetAccount}
          statusQr={state?.current}
        />
      )}
      <div className="permission-actions">
        {state && (
          <button className="text-button" disabled={busy} onClick={refresh}>
            発行状態を確認
          </button>
        )}
        <button className="text-button" onClick={close}>
          QR管理を閉じる
        </button>
      </div>
    </section>
  );
}

function openQrForDemo(url: string, employee: string) {
  const target = new URL(url);
  target.searchParams.set("demo", employee);
  window.open(target.href, "_blank", "noopener,noreferrer");
}
