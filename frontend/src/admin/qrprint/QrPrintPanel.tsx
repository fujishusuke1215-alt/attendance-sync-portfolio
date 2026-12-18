import { useEffect, useId, useRef, useState, type FormEvent } from "react";
import { ApiError, employeeApi, errorCode } from "../../api";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { useResource } from "../../useResource";
import { QrBackgrounds, useBackground } from "./QrBackgrounds";
import {
  downloadImage,
  printDesignPath,
  readCurrentQr,
  useQrStatus,
  type PrintableQr,
  type PrintDesignState,
} from "./qrPrintApi";
import {
  centered,
  drawPoster,
  paperSizes,
  validateDesign,
} from "./qrPrintLayout";

type Props = {
  path: string;
  label: string;
  prefix: string;
  employee: Employee;
  resetAccount: () => void;
  statusQr: PrintableQr | null | undefined;
};

export function isPrintBlocked(code: string | undefined) {
  return (
    code !== undefined &&
    [
      "access_denied",
      "authentication_required",
      "event_qr_ended",
      "event_occurrence_ended",
      "event_series_hidden",
      "event_occurrence_hidden",
      "event_occurrence_not_found",
    ].includes(code)
  );
}

export function QrPrintPanel(props: Props) {
  const settings = useResource<PrintDesignState>(
    printDesignPath(props.path),
    props.employee,
  );
  const qr = useQrStatus<{ canModify?: boolean }>(props.path, props.employee);
  if (settings.resource.kind === "error")
    return (
      <Failure
        code={settings.resource.code}
        retry={settings.retry}
        resetAccount={props.resetAccount}
      />
    );
  if (qr.resource.kind === "error")
    return (
      <Failure
        code={qr.resource.code}
        retry={qr.retry}
        resetAccount={props.resetAccount}
      />
    );
  if (settings.resource.kind !== "success" || qr.resource.kind !== "success")
    return <p role="status">印刷デザインを読み込んでいます。</p>;
  if (qr.resource.value.canModify === false)
    return <Failure code="event_occurrence_ended" />;
  return (
    <PrintEditor
      {...props}
      settings={settings.resource.value}
      initialQr={qr.resource.value.current}
      reloadSettings={settings.retry}
    />
  );
}

const coordinates = [
  { field: "qrX", label: "左からの位置（%）" },
  { field: "qrY", label: "上からの位置（%）" },
  { field: "qrPercent", label: "QRの大きさ（短辺の%）" },
] as const;

function PrintEditor({
  path,
  label,
  prefix,
  employee,
  resetAccount,
  settings,
  initialQr,
  reloadSettings,
  statusQr,
}: Props & {
  settings: PrintDesignState;
  initialQr: PrintableQr | null;
  reloadSettings: () => void;
}) {
  const [design, setDesign] = useState(settings.design);
  const [revision, setRevision] = useState(settings.revision);
  const [customPaper, setCustomPaper] = useState(
    !paperSizes.some(
      (size) => size.width === design.width && size.height === design.height,
    ),
  );
  const [qr, setQr] = useState(initialQr);
  const lastStatus = useRef(statusQr);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [backgroundBusy, setBackgroundBusy] = useState(false);
  const pending = useRef<AbortController | null>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const title = useId();
  const limits = settings.limits;
  const locked = statusQr === undefined || isPrintBlocked(error);
  const validation = validateDesign(design, limits);
  const background = useBackground(design.backgroundId, employee);
  const ready =
    !locked && !validation && (!design.backgroundId || !!background.image);
  const paper = paperSizes.find(
    (size) => size.width === design.width && size.height === design.height,
  );

  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    if (statusQr === undefined || statusQr === lastStatus.current) return;
    lastStatus.current = statusQr;
    setQr(statusQr);
  }, [statusQr]);
  useEffect(() => {
    if (canvas.current && ready)
      drawPoster(canvas.current, design, limits, qr?.grid, background.image);
  }, [design, limits, qr, ready, background.image]);

  async function run(action: "save" | "png" | "refresh") {
    if (
      pending.current ||
      locked ||
      backgroundBusy ||
      (validation && action !== "refresh") ||
      (action === "png" && !ready)
    )
      return;
    const controller = new AbortController();
    const signal = controller.signal;
    pending.current = controller;
    setBusy(true);
    setNotice("");
    setError(undefined);
    try {
      if (action === "save") {
        const { value } = await employeeApi<PrintDesignState>(
          printDesignPath(path),
          employee,
          {
            method: "PUT",
            body: JSON.stringify({ design, expectedRevision: revision }),
            signal,
          },
        );
        if (signal.aborted) return;
        setDesign(value.design);
        setRevision(value.revision);
        setNotice("印刷設定を保存しました。");
        return;
      }

      const current = await readCurrentQr("poster", path, employee, signal);
      if (signal.aborted) return;
      setQr(current);
      if (action === "refresh") return;
      const output = canvas.current;
      if (!output) throw new ApiError("qr_print_png_failed");
      drawPoster(output, design, limits, current.grid, background.image);
      const blob = await new Promise<Blob>((resolve, reject) =>
        output.toBlob(
          (image) =>
            image
              ? resolve(image)
              : reject(new ApiError("qr_print_png_failed")),
          "image/png",
        ),
      );
      const latest = await readCurrentQr("poster", path, employee, signal);
      if (signal.aborted) return;
      if (latest.revision !== current.revision || latest.url !== current.url) {
        setQr(latest);
        throw new ApiError("qr_state_changed");
      }
      const url = URL.createObjectURL(blob);
      try {
        downloadImage(url, prefix + current.revision + ".png");
      } finally {
        window.setTimeout(() => URL.revokeObjectURL(url), 1000);
      }
    } catch (cause) {
      if (!signal.aborted) {
        const code = errorCode(cause);
        if (code === "qr_print_unissued" || isPrintBlocked(code)) setQr(null);
        setError(code);
      }
    } finally {
      pending.current = null;
      if (!signal.aborted) setBusy(false);
    }
  }

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void run("save");
  }

  return (
    <section className="qr-print-editor" aria-labelledby={title}>
      <h3 id={title}>印刷デザイン</h3>
      <p>
        印刷するQRコード　<strong>{label}</strong>
      </p>
      <p className="field-help">
        用紙と背景を選び、見出しや案内文を添えられます。設定を保存してもQRコードは変わりません。
      </p>
      <div className="qr-print-columns">
        <form className="event-form" onSubmit={save}>
          <fieldset disabled={busy || locked}>
            <QrBackgrounds
              employee={employee}
              resetAccount={resetAccount}
              limits={limits}
              selected={design.backgroundId}
              busy={backgroundBusy}
              setBusy={setBackgroundBusy}
              select={(backgroundId, previousId) =>
                setDesign((current) =>
                  current.backgroundId !== previousId
                    ? current
                    : {
                        ...current,
                        backgroundId,
                        backgroundZoom: 100,
                        backgroundX: 50,
                        backgroundY: 50,
                      },
                )
              }
            />
            {design.backgroundId && (
              <div className="qr-print-coordinates">
                {(
                  [
                    ["backgroundZoom", "背景の拡大率（%）"],
                    ["backgroundX", "背景の横位置（%）"],
                    ["backgroundY", "背景の縦位置（%）"],
                  ] as const
                ).map(([field, label]) => (
                  <label key={field}>
                    {label}
                    <input
                      type="number"
                      value={Number.isNaN(design[field]) ? "" : design[field]}
                      onChange={(event) =>
                        setDesign({
                          ...design,
                          [field]: event.target.valueAsNumber,
                        })
                      }
                    />
                  </label>
                ))}
              </div>
            )}
            <label>
              用紙
              <select
                value={customPaper ? "custom" : (paper?.label ?? "custom")}
                onChange={(event) => {
                  const size = paperSizes.find(
                    (paper) => paper.label === event.target.value,
                  );
                  setCustomPaper(!size);
                  if (size)
                    setDesign(
                      centered({
                        ...design,
                        width: size.width,
                        height: size.height,
                      }),
                    );
                }}
              >
                {paperSizes.map(({ label }) => (
                  <option key={label}>{label}</option>
                ))}
                <option value="custom">幅と高さを指定</option>
              </select>
            </label>
            {customPaper && (
              <div className="event-date-fields">
                {(["width", "height"] as const).map((field) => (
                  <label key={field}>
                    {field === "width" ? "幅（px）" : "高さ（px）"}
                    <input
                      type="number"
                      value={Number.isNaN(design[field]) ? "" : design[field]}
                      onChange={(event) =>
                        setDesign({
                          ...design,
                          [field]: event.target.valueAsNumber,
                        })
                      }
                    />
                  </label>
                ))}
              </div>
            )}
            <label>
              見出し
              <input
                value={design.headline}
                onChange={(event) =>
                  setDesign({ ...design, headline: event.target.value })
                }
              />
            </label>
            <label>
              案内文
              <textarea
                value={design.guidance}
                rows={3}
                onChange={(event) =>
                  setDesign({ ...design, guidance: event.target.value })
                }
              />
            </label>
            <fieldset>
              <legend>QRの配置</legend>
              <div className="qr-print-coordinates">
                {coordinates.map(({ label, field }) => (
                  <label key={field}>
                    {label}
                    <input
                      type="number"
                      value={Number.isNaN(design[field]) ? "" : design[field]}
                      onChange={(event) =>
                        setDesign({
                          ...design,
                          [field]: event.target.valueAsNumber,
                        })
                      }
                    />
                  </label>
                ))}
              </div>
              <button
                className="text-button"
                type="button"
                onClick={() => setDesign(centered(design))}
              >
                中央に配置
              </button>
            </fieldset>
            {validation && (
              <p role="alert" className="notice notice-error">
                {validation}
              </p>
            )}
            <div className="permission-actions">
              <button
                className="button"
                type="submit"
                disabled={
                  backgroundBusy ||
                  !!validation ||
                  error === "qr_print_design_changed"
                }
              >
                印刷設定を保存
              </button>
              <button
                className="button button-secondary"
                type="button"
                disabled={backgroundBusy || !ready || !qr}
                onClick={() => void run("png")}
              >
                印刷用PNGをダウンロード
              </button>
            </div>
          </fieldset>
        </form>
        <div className="qr-print-preview">
          <p>
            {locked
              ? "現在、印刷設定の変更と印刷用PNGの保存はできません。"
              : qr
                ? "プレビュー中のQRコード　発行番号 " + qr.revision
                : "発行後に印刷用PNGを保存できます。"}
          </p>
          {background.error && (
            <Failure
              code={background.error}
              retry={background.retry}
              resetAccount={resetAccount}
            />
          )}
          {!background.error && design.backgroundId && !background.image && (
            <p role="status">背景画像を読み込んでいます。</p>
          )}
          {ready && (
            <canvas ref={canvas} role="img" aria-label="印刷プレビュー" />
          )}
          <button
            className="text-button"
            type="button"
            disabled={busy || locked || backgroundBusy}
            onClick={() => void run("refresh")}
          >
            現在のQRを確認
          </button>
        </div>
      </div>
      {busy && <p role="status">処理しています。</p>}
      {notice && (
        <p className="notice notice-success" role="status">
          {notice}
        </p>
      )}
      {error && <Failure code={error} resetAccount={resetAccount} />}
      {error === "qr_print_design_changed" && (
        <button
          className="text-button"
          type="button"
          disabled={locked || backgroundBusy}
          onClick={reloadSettings}
        >
          保存済みの設定を読み込む
        </button>
      )}
    </section>
  );
}
