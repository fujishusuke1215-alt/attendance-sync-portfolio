import { useEffect, useId, useRef, useState } from "react";
import { dateLabel } from "../../calendar";
import { Failure } from "../../Failure";
import type { Employee } from "../../identity/demoAccounts";
import { useResource } from "../../useResource";
import { EventCreateForm } from "./EventCreateForm";
import { EventEditForm } from "./EventEditForm";
import { EventQrPanel } from "./EventQrPanel";
import { HiddenEventsPanel } from "./HiddenEventsPanel";
import { HiddenSeriesPanel } from "./HiddenSeriesPanel";
import { EventVisibilityAction } from "./EventVisibilityAction";
import {
  eventsPath,
  type EventEditTarget,
  type EventList,
  type Occurrence,
  type Series,
} from "./eventApi";

const stateLabels: Record<Occurrence["state"], string> = {
  upcoming: "開催前",
  in_progress: "開催期間中",
  ended: "終了",
};

type Props = {
  employee: Employee;
  resetAccount: () => void;
  publicDemo: boolean;
};

export function AdminEventsPanel(props: Props) {
  const [view, setView] = useState<
    "visible" | "hiddenOccurrences" | "hiddenSeries"
  >("visible");
  return (
    <section className="card admin-events">
      <h1>イベント作成・QR管理</h1>
      <p className="section-help">
        「月例勉強会」がシリーズ、「12月の勉強会」が開催回です。開催回ごとに出席用のQRコードを発行します。
      </p>
      {props.publicDemo && (
        <p className="notice notice-quiet" role="note">
          デモには、見本のイベントと操作履歴があらかじめ入っています。
        </p>
      )}
      <nav className="tabs" aria-label="イベントの表示">
        <button
          aria-pressed={view === "visible"}
          onClick={() => setView("visible")}
        >
          通常の開催回
        </button>
        <button
          aria-pressed={view === "hiddenOccurrences"}
          onClick={() => setView("hiddenOccurrences")}
        >
          非表示の開催回
        </button>
        <button
          aria-pressed={view === "hiddenSeries"}
          onClick={() => setView("hiddenSeries")}
        >
          非表示のシリーズ
        </button>
      </nav>
      {view === "visible" && <VisibleEventsPanel {...props} />}
      {view === "hiddenOccurrences" && <HiddenEventsPanel {...props} />}
      {view === "hiddenSeries" && <HiddenSeriesPanel {...props} />}
    </section>
  );
}

function VisibleEventsPanel({ employee, resetAccount, publicDemo }: Props) {
  const { resource, retry } = useResource<EventList>(eventsPath, employee);
  const [target, setTarget] = useState<Pick<Series, "id" | "name"> | null>(
    null,
  );
  const [result, setResult] = useState("");
  const [selectedSeriesId, setSelectedSeriesId] = useState<string>();
  const [selectedOccurrenceId, setSelectedOccurrenceId] = useState<string>();
  const [showQr, setShowQr] = useState(false);
  const [editing, setEditing] = useState<EventEditTarget | null>(null);
  const [seriesQuery, setSeriesQuery] = useState("");
  const [occurrenceQuery, setOccurrenceQuery] = useState("");
  const [newestFirst, setNewestFirst] = useState(false);
  const sortDescription = useId();
  const [step, setStep] = useState<"series" | "occurrences" | "detail">(
    "series",
  );
  const previousStep = useRef(step);
  const seriesTrigger = useRef<HTMLButtonElement | null>(null);
  const occurrenceTrigger = useRef<HTMLButtonElement | null>(null);
  const occurrencesHeading = useRef<HTMLHeadingElement>(null);
  const detailHeading = useRef<HTMLHeadingElement>(null);
  const [isNarrow, setIsNarrow] = useState(
    () =>
      typeof window !== "undefined" &&
      window.matchMedia("(max-width: 47.999rem)").matches,
  );
  const qrVisible = showQr && (!isNarrow || step === "detail");
  const canCreate = resource.kind !== "error";
  const groups =
    resource.kind === "success"
      ? [...resource.value.series].sort(
          (left, right) =>
            left.name.localeCompare(right.name, "ja") ||
            left.id.localeCompare(right.id),
        )
      : [];
  const defaultSeries =
    groups.find((series) =>
      series.occurrences.some(
        (occurrence) => occurrence.state === "in_progress",
      ),
    ) ?? groups[0];
  const selectedSeries =
    groups.find((series) => series.id === selectedSeriesId) ?? defaultSeries;
  const occurrences = selectedSeries
    ? [...selectedSeries.occurrences].sort((left, right) => {
        const dateOrder = left.startDate.localeCompare(right.startDate);
        if (dateOrder !== 0) return newestFirst ? -dateOrder : dateOrder;
        return (
          left.occurrenceNumber - right.occurrenceNumber ||
          left.id.localeCompare(right.id)
        );
      })
    : [];
  const normalizedOccurrenceQuery = occurrenceQuery
    .trim()
    .normalize("NFKC")
    .toLocaleLowerCase("ja");
  const filteredOccurrences = occurrences.filter((occurrence) =>
    `${occurrence.occurrenceNumber} ${occurrence.name} ${occurrence.startDate} ${occurrence.endDate}`
      .normalize("NFKC")
      .toLocaleLowerCase("ja")
      .includes(normalizedOccurrenceQuery),
  );
  const normalizedSeriesQuery = seriesQuery
    .trim()
    .normalize("NFKC")
    .toLocaleLowerCase("ja");
  const filteredGroups = groups.filter((series) =>
    series.name
      .normalize("NFKC")
      .toLocaleLowerCase("ja")
      .includes(normalizedSeriesQuery),
  );
  const selectedOccurrence = selectedSeries?.occurrences.find(
    (occurrence) => occurrence.id === selectedOccurrenceId,
  );

  useEffect(() => {
    const media = window.matchMedia("(max-width: 47.999rem)");
    const update = () => setIsNarrow(media.matches);
    update();
    media.addEventListener("change", update);
    return () => media.removeEventListener("change", update);
  }, []);

  useEffect(() => {
    const previous = previousStep.current;
    previousStep.current = step;
    if (!isNarrow || previous === step) return;
    if (step === "detail") detailHeading.current?.focus();
    else if (step === "series") seriesTrigger.current?.focus();
    else if (previous === "detail") occurrenceTrigger.current?.focus();
    else occurrencesHeading.current?.focus();
  }, [isNarrow, step]);

  useEffect(() => {
    if (resource.kind !== "success") return;
    if (!groups.some((series) => series.id === selectedSeriesId)) {
      setSelectedSeriesId(defaultSeries?.id);
      setSelectedOccurrenceId(undefined);
      setShowQr(false);
      return;
    }
    if (
      selectedOccurrenceId &&
      !selectedSeries?.occurrences.some(
        (occurrence) => occurrence.id === selectedOccurrenceId,
      )
    ) {
      setSelectedOccurrenceId(undefined);
      setShowQr(false);
    }
  }, [
    groups,
    defaultSeries,
    resource.kind,
    selectedOccurrenceId,
    selectedSeries,
    selectedSeriesId,
  ]);

  function select(series: Pick<Series, "id" | "name"> | null) {
    setTarget(series);
    setEditing(null);
    setResult("");
  }

  function selectSeries(series: Series) {
    setSelectedSeriesId(series.id);
    setSelectedOccurrenceId(undefined);
    setShowQr(false);
    setOccurrenceQuery("");
    setTarget(null);
    setEditing(null);
    setResult("");
    setStep("occurrences");
  }

  function selectOccurrence(occurrence: Occurrence) {
    setSelectedOccurrenceId(occurrence.id);
    setShowQr(true);
    setEditing(null);
    setTarget(null);
    setResult("");
    setStep("detail");
  }

  function openEditor(target: EventEditTarget) {
    setEditing(target);
    setResult("");
  }

  function reloadEditor() {
    setEditing(null);
    retry();
  }

  return (
    <>
      {canCreate && (
        <div className="event-editor">
          {target && (
            <button className="text-button" onClick={() => select(null)}>
              シリーズ作成に戻る
            </button>
          )}
          <EventCreateForm
            key={target?.id ?? "series"}
            employee={employee}
            target={target}
            resetAccount={resetAccount}
            onSuccess={() => {
              setResult(
                target
                  ? "開催回を追加しました。"
                  : "シリーズと第1回を作成しました。",
              );
              retry();
            }}
          />
        </div>
      )}
      {result && (
        <p role="status" className="notice notice-success">
          {result}
        </p>
      )}
      {resource.kind === "loading" && (
        <p role="status">一覧を確認しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      <div className="event-qr-grid" data-role="event-qr-grid">
        <div className="event-qr-grid-lists">
          <section
            className="event-qr-grid-panel event-qr-grid-series"
            aria-label="イベントシリーズ"
            hidden={isNarrow && step !== "series"}
          >
            <h2>イベントシリーズ</h2>
            <label className="event-qr-grid-search">
              シリーズ名を検索
              <input
                type="search"
                value={seriesQuery}
                onChange={(event) => setSeriesQuery(event.currentTarget.value)}
              />
            </label>
            {seriesQuery && (
              <button
                className="text-button"
                type="button"
                onClick={() => setSeriesQuery("")}
              >
                シリーズ検索をクリア
              </button>
            )}
            {resource.kind === "success" && groups.length === 0 && (
              <p role="status">イベントシリーズはまだありません。</p>
            )}
            {resource.kind === "success" &&
              groups.length > 0 &&
              filteredGroups.length === 0 && (
                <p role="status">該当するシリーズはありません。</p>
              )}
            <ul className="event-series-list event-qr-series-list">
              {filteredGroups.map((series) => (
                <li className="event-series" key={series.id}>
                  <div className="event-series-heading">
                    <button
                      className="event-qr-series-select"
                      type="button"
                      aria-pressed={series.id === selectedSeries?.id}
                      onClick={(event) => {
                        seriesTrigger.current = event.currentTarget;
                        selectSeries(series);
                      }}
                    >
                      {series.name}
                    </button>
                    <div className="event-qr-series-actions">
                      <button
                        className="text-button"
                        type="button"
                        onClick={() => {
                          setSelectedSeriesId(series.id);
                          setSelectedOccurrenceId(undefined);
                          setShowQr(false);
                          setOccurrenceQuery("");
                          openEditor({
                            kind: "series",
                            id: series.id,
                            name: series.name,
                            editRevision: series.editRevision,
                          });
                        }}
                      >
                        シリーズ名を編集
                      </button>
                      <button
                        className="text-button"
                        type="button"
                        onClick={() => {
                          selectSeries(series);
                          select(series);
                          if (isNarrow) setStep("occurrences");
                        }}
                      >
                        このシリーズに開催回を追加
                      </button>
                      <EventVisibilityAction
                        target={{
                          kind: "series",
                          id: series.id,
                          name: series.name,
                        }}
                        hide
                        employee={employee}
                        resetAccount={resetAccount}
                        onChange={(changed) => {
                          if (target?.id === series.id) setTarget(null);
                          if (
                            editing?.id === series.id ||
                            series.occurrences.some(
                              (entry) => entry.id === editing?.id,
                            )
                          )
                            setEditing(null);
                          if (series.id === selectedSeriesId) {
                            setSelectedSeriesId(undefined);
                            setSelectedOccurrenceId(undefined);
                            setShowQr(false);
                            setStep("series");
                          }
                          setResult(
                            changed
                              ? "シリーズを非表示にしました。"
                              : "シリーズはすでに非表示です。",
                          );
                          retry();
                        }}
                      />
                    </div>
                  </div>
                  {editing?.kind === "series" && editing.id === series.id && (
                    <EventEditForm
                      target={editing}
                      employee={employee}
                      resetAccount={resetAccount}
                      onSaved={() => {
                        setResult("変更を保存しました。");
                        reloadEditor();
                      }}
                      onReload={reloadEditor}
                      onCancel={() => setEditing(null)}
                    />
                  )}
                </li>
              ))}
            </ul>
          </section>

          <section
            className="event-qr-grid-panel event-qr-grid-occurrences"
            aria-label="開催回一覧"
            hidden={isNarrow && step !== "occurrences"}
          >
            <button
              className="event-qr-grid-back"
              type="button"
              onClick={() => setStep("series")}
            >
              シリーズ一覧へ戻る
            </button>
            <h2 ref={occurrencesHeading} tabIndex={-1}>
              {selectedSeries?.name ?? "開催回一覧"}
            </h2>
            {selectedSeries ? (
              <>
                <label className="event-qr-grid-search">
                  開催回名を検索
                  <input
                    type="search"
                    value={occurrenceQuery}
                    onChange={(event) =>
                      setOccurrenceQuery(event.currentTarget.value)
                    }
                  />
                </label>
                {occurrenceQuery && (
                  <button
                    className="text-button"
                    type="button"
                    onClick={() => setOccurrenceQuery("")}
                  >
                    開催回検索をクリア
                  </button>
                )}
                <div className="event-qr-occurrence-header">
                  <button
                    type="button"
                    className="text-button"
                    aria-describedby={sortDescription}
                    onClick={() => setNewestFirst((value) => !value)}
                  >
                    開催日で並べ替え
                  </button>
                  <span id={sortDescription} role="status">
                    {newestFirst ? "新しい順" : "古い順"}
                  </span>
                </div>
                <ul
                  className="event-occurrence-list event-qr-occurrence-list"
                  aria-label={selectedSeries.name + "の開催回"}
                >
                  {filteredOccurrences.map((occurrence) => {
                    const selected = selectedOccurrenceId === occurrence.id;
                    const dateText =
                      occurrence.endDate !== occurrence.startDate
                        ? `${dateLabel(occurrence.startDate)} ～ ${dateLabel(occurrence.endDate)}`
                        : dateLabel(occurrence.startDate);
                    return (
                      <li
                        className="event-qr-occurrence-row"
                        key={occurrence.id}
                      >
                        <button
                          className="event-qr-occurrence-select"
                          type="button"
                          aria-label={`開催回の詳細を表示 第${occurrence.occurrenceNumber}回 ${occurrence.name}`}
                          aria-current={selected ? "true" : undefined}
                          onClick={(event) => {
                            occurrenceTrigger.current = event.currentTarget;
                            selectOccurrence(occurrence);
                          }}
                        >
                          <span>第{occurrence.occurrenceNumber}回</span>
                          <strong>{occurrence.name}</strong>
                          <span>{dateText}</span>
                          <span className="tag tag-quiet">
                            {stateLabels[occurrence.state]}
                          </span>
                        </button>
                        <div className="event-qr-occurrence-actions">
                          <button
                            className="text-button"
                            type="button"
                            onClick={() => {
                              setSelectedOccurrenceId(occurrence.id);
                              setShowQr(false);
                              openEditor({ kind: "occurrence", ...occurrence });
                            }}
                          >
                            開催回を編集
                          </button>
                          <button
                            className="text-button"
                            type="button"
                            aria-expanded={selected && qrVisible}
                            onClick={(event) => {
                              occurrenceTrigger.current = event.currentTarget;
                              if (!selected) selectOccurrence(occurrence);
                              else {
                                setShowQr(!qrVisible);
                                setStep("detail");
                              }
                            }}
                          >
                            QRを表示・管理
                          </button>
                          <EventVisibilityAction
                            target={{ kind: "occurrence", ...occurrence }}
                            hide
                            employee={employee}
                            resetAccount={resetAccount}
                            onChange={(changed) => {
                              if (editing?.id === occurrence.id)
                                setEditing(null);
                              if (selectedOccurrenceId === occurrence.id) {
                                setSelectedOccurrenceId(undefined);
                                setShowQr(false);
                                setStep("occurrences");
                              }
                              setResult(
                                changed
                                  ? "開催回を非表示にしました。"
                                  : "開催回はすでに非表示です。",
                              );
                              retry();
                            }}
                          />
                        </div>
                        {editing?.kind === "occurrence" &&
                          editing.id === occurrence.id && (
                            <EventEditForm
                              target={editing}
                              employee={employee}
                              resetAccount={resetAccount}
                              onSaved={() => {
                                setResult("変更を保存しました。");
                                reloadEditor();
                              }}
                              onReload={reloadEditor}
                              onCancel={() => setEditing(null)}
                            />
                          )}
                      </li>
                    );
                  })}
                </ul>
                {filteredOccurrences.length === 0 && (
                  <p role="status">
                    {occurrences.length === 0
                      ? "このシリーズに表示できる開催回はありません。"
                      : "該当する開催回はありません。"}
                  </p>
                )}
              </>
            ) : (
              <p>シリーズ一覧から選択してください。</p>
            )}
          </section>
        </div>

        <section
          className="event-qr-grid-panel event-qr-grid-detail"
          aria-label="選択した開催回の詳細"
          hidden={isNarrow && step !== "detail"}
        >
          <button
            className="event-qr-grid-back"
            type="button"
            onClick={() => {
              setShowQr(false);
              setStep("occurrences");
            }}
          >
            開催回一覧へ戻る
          </button>
          {selectedOccurrence && selectedSeries ? (
            <>
              <h2 ref={detailHeading} tabIndex={-1}>
                選択した開催回の詳細
              </h2>
              <dl className="event-qr-detail-summary">
                <div>
                  <dt>シリーズ</dt>
                  <dd>{selectedSeries.name}</dd>
                </div>
                <div>
                  <dt>開催回</dt>
                  <dd>
                    第{selectedOccurrence.occurrenceNumber}回 ·{" "}
                    {selectedOccurrence.name}
                  </dd>
                </div>
                <div>
                  <dt>開催日</dt>
                  <dd>
                    {selectedOccurrence.endDate !== selectedOccurrence.startDate
                      ? `${dateLabel(selectedOccurrence.startDate)} ～ ${dateLabel(selectedOccurrence.endDate)}`
                      : dateLabel(selectedOccurrence.startDate)}
                  </dd>
                </div>
                <div>
                  <dt>開催状態</dt>
                  <dd>{stateLabels[selectedOccurrence.state]}</dd>
                </div>
              </dl>
              {qrVisible ? (
                <EventQrPanel
                  key={selectedOccurrence.id}
                  occurrenceId={selectedOccurrence.id}
                  employee={employee}
                  resetAccount={resetAccount}
                  publicDemo={publicDemo}
                  close={() => setShowQr(false)}
                />
              ) : (
                <button
                  className="button button-secondary"
                  type="button"
                  onClick={() => setShowQr(true)}
                >
                  QR管理を再表示
                </button>
              )}
            </>
          ) : (
            <>
              <h2>選択した開催回の詳細</h2>
              <p>一覧から開催回を選ぶと、日程とQRコードを確認できます。</p>
            </>
          )}
        </section>
      </div>
    </>
  );
}
