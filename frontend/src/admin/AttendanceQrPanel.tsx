import { useRef, useState } from "react";
import { employeeApi, errorCode, post } from "../api";
import { dateLabel, timeLabel, tokyoDate } from "../calendar";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { useResource } from "../useResource";
import { useQrStatus, openQrForDemo } from "./qrprint/qrPrintApi";
import { QrImageDownload } from "./qrprint/QrImageDownload";
import { QrPrintPanel } from "./qrprint/QrPrintPanel";
import { attendanceQrPath, type AttendanceQrAudit } from "./attendanceQrApi";

type Props = { employee: Employee; resetAccount: () => void };

export function AttendanceQrPanel({
  employee,
  resetAccount,
  publicDemo,
}: Props & { publicDemo: boolean }) {
  const { resource, retry: reloadQr } = useQrStatus(attendanceQrPath, employee);
  const [pendingRevision, setPendingRevision] = useState<string>();
  const [busy, setBusy] = useState(false);
  const submitting = useRef(false);
  const [notice, setNotice] = useState("");
  const [error, setError] = useState<string>();
  const [auditVersion, setAuditVersion] = useState(0);
  const [printOpen, setPrintOpen] = useState(false);

  function refresh() {
    setError(undefined);
    setPendingRevision(undefined);
    reloadQr();
    setAuditVersion((value) => value + 1);
  }

  async function update(revision?: string) {
    if (submitting.current) return;
    submitting.current = true;
    setBusy(true);
    setNotice("");
    setError(undefined);
    try {
      if (revision === undefined) {
        await employeeApi(attendanceQrPath, employee, { method: "POST" });
      } else {
        await employeeApi(
          attendanceQrPath + "/rotate",
          employee,
          post({ expectedRevision: revision }),
        );
      }
      setNotice(
        revision
          ? "QRを更新しました。掲示しているQRを差し替えてください。"
          : "出社打刻用QRを発行しました。",
      );
      refresh();
    } catch (cause) {
      setPendingRevision(undefined);
      setError(errorCode(cause));
      setAuditVersion((value) => value + 1);
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  const current = resource.kind === "success" ? resource.value.current : null;
  return (
    <section className="card permission-card">
      <h1>出社打刻用QR</h1>
      <p className="section-help">
        職場に掲示するQRコードを発行します。社員はスマートフォンで読み取り、本人確認を済ませると出社時刻を記録できます。
      </p>
      <div className="permission-content attendance-qr-content">
        <p className="notice notice-quiet">
          {publicDemo
            ? "デモでは発行後に「新入社員として打刻する」を押してください。データはブラウザーごとに分かれているため、別の端末ではこのQRコードを使えません。"
            : "このPCで新入社員の打刻を試せます。スマートフォンで試す場合は先にPCの接続用QRを読み取り、同じブラウザーで出社打刻用QRを開いてください。"}
        </p>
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
        {resource.kind === "success" && (
          <>
            {current ? (
              <>
                <p className="attendance-qr-revision">
                  発行番号 {current.revision} ·{" "}
                  <QrTime instant={current.issuedAt} />
                </p>
                <img
                  className="attendance-qr-image"
                  src={current.image}
                  alt="掲示用の出社打刻QR"
                  width={280}
                  height={280}
                />
                <button
                  className="button button-secondary"
                  type="button"
                  onClick={() => openQrForDemo(current.url, "pending")}
                >
                  {publicDemo
                    ? "新入社員として打刻する"
                    : "このPCで架空の新入社員としてQRを開く"}
                </button>
                <div className="permission-actions">
                  <QrImageDownload
                    path={attendanceQrPath}
                    employee={employee}
                    resetAccount={resetAccount}
                    refresh={refresh}
                    prefix="attendance-qr-"
                    revision={current.revision}
                  />
                  <button
                    className="button button-secondary"
                    disabled={
                      busy ||
                      pendingRevision !== undefined ||
                      error !== undefined
                    }
                    onClick={() => setPendingRevision(current.revision)}
                  >
                    QRを更新
                  </button>
                </div>
              </>
            ) : (
              <div>
                <p>出社用のQRコードはまだありません。</p>
                <button
                  className="button"
                  disabled={busy || error !== undefined}
                  onClick={() => void update()}
                >
                  QRを初回発行
                </button>
              </div>
            )}
            <button
              className="text-button attendance-qr-refresh"
              disabled={busy}
              onClick={refresh}
            >
              発行状態を確認
            </button>
            <button
              className="button button-secondary"
              aria-expanded={printOpen}
              onClick={() => setPrintOpen(!printOpen)}
            >
              {printOpen ? "印刷デザインを閉じる" : "印刷デザインを開く"}
            </button>
          </>
        )}
        {pendingRevision !== undefined && (
          <div className="notice" role="group" aria-label="QR更新の確認">
            <strong>現在掲示しているQRが使えなくなります。</strong>
            <p>更新後は、発行された新しいQRを掲示してください。</p>
            <div className="permission-actions">
              <button
                className="button"
                disabled={busy}
                onClick={() => void update(pendingRevision)}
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
        {printOpen && (
          <QrPrintPanel
            path={attendanceQrPath}
            label="出社打刻用QR"
            prefix="attendance-qr-print-"
            employee={employee}
            resetAccount={resetAccount}
            statusQr={resource.kind === "success" ? current : undefined}
          />
        )}
        {resource.kind === "success" && (
          <AuditList
            key={auditVersion}
            employee={employee}
            resetAccount={resetAccount}
          />
        )}
      </div>
    </section>
  );
}

const outcomeLabels = {
  changed: "成功",
  denied: "権限不足で拒否",
  conflict: "発行状態が変わったため拒否",
};

function AuditList({ employee, resetAccount }: Props) {
  const { resource, retry } = useResource<AttendanceQrAudit>(
    attendanceQrPath + "/audit",
    employee,
  );
  return (
    <section>
      <h2>最近の発行・更新記録</h2>
      {resource.kind === "loading" && (
        <p role="status">発行・更新記録を取得しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      {resource.kind === "success" &&
        (resource.value.entries.length === 0 ? (
          <p>発行・更新記録はありません。</p>
        ) : (
          <ul className="audit-entries" aria-label="QR発行と更新の記録">
            {resource.value.entries.map((entry) => (
              <li key={entry.id}>
                <div className="audit-heading">
                  <strong>
                    {entry.action === "issue" ? "初回発行" : "更新"}
                  </strong>
                  <span className="tag tag-quiet">
                    {outcomeLabels[entry.outcome]}
                  </span>
                </div>
                <QrTime instant={entry.occurredAt} />
                <dl>
                  <div>
                    <dt>操作者</dt>
                    <dd>{entry.actorName ?? entry.actorId}</dd>
                  </div>
                  {entry.revision && (
                    <div>
                      <dt>発行番号</dt>
                      <dd>{entry.revision}</dd>
                    </div>
                  )}
                </dl>
              </li>
            ))}
          </ul>
        ))}
    </section>
  );
}

function QrTime({ instant }: { instant: string }) {
  return (
    <time dateTime={instant}>
      {dateLabel(tokyoDate(new Date(instant)))} {timeLabel(instant)} JST
    </time>
  );
}
