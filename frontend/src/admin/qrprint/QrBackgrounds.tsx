import { useEffect, useRef, useState } from "react";
import { ApiError, employeeApi, employeeResponse, errorCode } from "../../api";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { useResource } from "../../useResource";
import type { PrintLimits } from "./qrPrintLayout";

const path = "/api/v1/admin/qr-print-backgrounds";
type Background = { id: string; name: string; width: number; height: number };
type Usage = {
  seriesName: string | null;
  occurrenceName: string | null;
  occurrenceNumber: string | null;
  seriesHidden: boolean;
  occurrenceHidden: boolean;
};

function usageLabel(usage: Usage) {
  if (!usage.occurrenceName) return "出社用";
  const hidden =
    usage.seriesHidden || usage.occurrenceHidden ? "（非表示）" : "";
  return `${usage.seriesName} / 第${usage.occurrenceNumber}回 ${usage.occurrenceName}${hidden}`;
}

export function useBackground(id: string | null, employee: Employee) {
  const [loaded, setLoaded] = useState<{
    id: string;
    image?: ImageBitmap;
    error?: string;
  }>();
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    if (!id) return;
    const controller = new AbortController();
    let bitmap: ImageBitmap | undefined;
    void employeeResponse(path + "/" + encodeURIComponent(id), employee, {
      signal: controller.signal,
    })
      .then((response) => response.blob())
      .then((blob) => createImageBitmap(blob))
      .then((image) => {
        if (controller.signal.aborted) image.close();
        else {
          bitmap = image;
          setLoaded({ id, image });
        }
      })
      .catch((cause: unknown) => {
        if (!controller.signal.aborted)
          setLoaded({ id, error: errorCode(cause) });
      });
    return () => {
      controller.abort();
      bitmap?.close();
    };
  }, [id, employee, attempt]);
  return {
    image:
      id && loaded?.id === id && loaded.image?.width ? loaded.image : undefined,
    error: id && loaded?.id === id ? loaded.error : undefined,
    retry: () => {
      setLoaded(undefined);
      setAttempt(attempt + 1);
    },
  };
}

function DeletionPreview({
  background,
  employee,
}: {
  background: Background;
  employee: Employee;
}) {
  const { image, error } = useBackground(background.id, employee);
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    if (!image || !canvas.current) return;
    const scale = Math.min(1, 160 / image.width, 100 / image.height);
    canvas.current.width = Math.max(1, Math.round(image.width * scale));
    canvas.current.height = Math.max(1, Math.round(image.height * scale));
    canvas.current
      .getContext("2d")
      ?.drawImage(image, 0, 0, canvas.current.width, canvas.current.height);
  }, [image]);
  return image ? (
    <canvas
      ref={canvas}
      role="img"
      aria-label={`削除対象: ${background.name}`}
    />
  ) : (
    <p role="status">
      {error ? "画像の見本を読み込めませんでした。" : "画像の見本を読み込み中"}
    </p>
  );
}

export function QrBackgrounds({
  employee,
  resetAccount,
  limits,
  selected,
  select,
  busy,
  setBusy,
}: {
  employee: Employee;
  resetAccount: () => void;
  limits: PrintLimits;
  selected: string | null;
  select: (id: string | null, previousId: string | null) => void;
  busy: boolean;
  setBusy: (value: boolean) => void;
}) {
  const { resource, retry } = useResource<Background[]>(path, employee);
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File>();
  const [name, setName] = useState("");
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState("");
  const [confirm, setConfirm] = useState<Background>();
  const [usages, setUsages] = useState<Usage[]>();
  const missingSelection =
    selected !== null &&
    resource.kind === "success" &&
    !resource.value.some(({ id }) => id === selected);
  const accepted =
    file &&
    ["image/png", "image/jpeg"].includes(file.type) &&
    file.size > 0 &&
    file.size <= limits.maxBackgroundBytes;

  async function register() {
    if (!file || !accepted || busy) return;
    setBusy(true);
    setError(undefined);
    setNotice("");
    setUsages(undefined);
    try {
      await employeeApi(path + "?" + new URLSearchParams({ name }), employee, {
        method: "POST",
        headers: { "Content-Type": file.type },
        body: file,
      });
      setNotice("背景を登録しました。一覧から選ぶと適用できます。");
      setFile(undefined);
      setName("");
      if (input.current) input.current.value = "";
      retry();
    } catch (cause) {
      setError(errorCode(cause));
    } finally {
      setBusy(false);
    }
  }

  async function remove(image: Background) {
    if (busy) return;
    setBusy(true);
    setError(undefined);
    setNotice("");
    setUsages(undefined);
    try {
      await employeeResponse(
        path + "/" + encodeURIComponent(image.id),
        employee,
        {
          method: "DELETE",
        },
      );
      select(null, image.id);
      setNotice("背景画像を削除しました。");
      retry();
    } catch (cause) {
      const code = errorCode(cause);
      if (code === "qr_background_in_use" && cause instanceof ApiError) {
        const details = cause.details as { usages?: Usage[] } | undefined;
        setUsages(details?.usages ?? []);
      } else {
        if (code === "qr_background_not_found") retry();
        setError(code);
      }
    } finally {
      setConfirm(undefined);
      setBusy(false);
    }
  }

  return (
    <fieldset disabled={busy}>
      <legend>背景画像</legend>
      <p>
        PNG・JPEG（5 MiB以下、縦横それぞれ{limits.maxSide}
        px以下、合計1,600万画素まで）。登録後に「使用する背景」から選んでください。
      </p>
      <label>
        登録する画像の名前
        <input value={name} onChange={(e) => setName(e.target.value)} />
      </label>
      <label>
        画像ファイル
        <input
          ref={input}
          type="file"
          accept="image/png,image/jpeg"
          onChange={(e) => setFile(e.target.files?.[0])}
        />
      </label>
      {file && !accepted && (
        <p role="alert">5 MiB以下のPNGまたはJPEGを選んでください。</p>
      )}
      <button
        type="button"
        className="button button-secondary"
        disabled={!accepted || !name.trim() || [...name.trim()].length > 200}
        onClick={() => void register()}
      >
        背景を登録
      </button>
      {error && <Failure code={error} resetAccount={resetAccount} />}
      {notice && <p role="status">{notice}</p>}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      {resource.kind === "success" && (
        <label>
          使用する背景
          <select
            value={selected ?? ""}
            onChange={(e) => select(e.target.value || null, selected)}
          >
            <option value="">背景なし</option>
            {selected && missingSelection && (
              <option value={selected} disabled>
                削除済みの背景（選び直してください）
              </option>
            )}
            {resource.value.map(({ id, name, width, height }) => (
              <option key={id} value={id}>
                {name}（{width} × {height} px）
              </option>
            ))}
          </select>
        </label>
      )}
      <button type="button" className="text-button" onClick={retry}>
        背景一覧を更新
      </button>
      {resource.kind === "success" && resource.value.length > 0 && (
        <details>
          <summary>登録済みの背景画像を管理</summary>
          <ul>
            {resource.value.map((image) => (
              <li key={image.id}>
                {image.name}（{image.width} × {image.height} px）{" "}
                <button
                  type="button"
                  className="text-button"
                  aria-label={`「${image.name}」を削除`}
                  onClick={() => {
                    setUsages(undefined);
                    setConfirm(image);
                  }}
                >
                  削除
                </button>
              </li>
            ))}
          </ul>
        </details>
      )}
      {confirm && (
        <div role="group" aria-label="背景画像の削除確認">
          <p>「{confirm.name}」を登録一覧から削除しますか？</p>
          <DeletionPreview
            key={confirm.id}
            background={confirm}
            employee={employee}
          />
          <button
            type="button"
            className="button button-secondary"
            onClick={() => void remove(confirm)}
          >
            削除を確定
          </button>
          <button
            type="button"
            className="text-button"
            onClick={() => setConfirm(undefined)}
          >
            キャンセル
          </button>
        </div>
      )}
      {usages && (
        <div className="notice notice-error" role="alert">
          <p>保存済みの印刷デザインで使用中のため削除できません。</p>
          {usages.length > 0 && (
            <ul>
              {usages.map((usage, i) => (
                <li key={i}>{usageLabel(usage)}</li>
              ))}
            </ul>
          )}
          <p>
            すべてのデザインで背景を解除または差し替えて保存してから、削除してください。
            非表示の開催回やシリーズは、編集する前に復元してください。
          </p>
        </div>
      )}
    </fieldset>
  );
}
