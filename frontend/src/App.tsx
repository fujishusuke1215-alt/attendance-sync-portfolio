import { useEffect, useRef, useState } from "react";
import { api, errorCode, post } from "./api";
import { Dashboard } from "./Dashboard";
import { AccountChoice, type DemoStartView } from "./identity/AccountChoice";
import { PreparingDemo } from "./identity/DemoIntroduction";
import { employees, isEmployee, type Employee } from "./identity/demoAccounts";
import { Failure } from "./Failure";
import {
  qrPath,
  useQrCheckIn,
  type ReplaceLocation,
} from "./checkin/useQrCheckIn";

import { announceBrowserSessionChange } from "./identity/sessionChanges";
import {
  useBrowserNavigation,
  type BrowserEntry,
} from "./identity/browserSession";

const sessionPath = "/demo/session";
interface Session {
  employee: Employee | null;
  managementEnabled: boolean;
  publicDemo?: boolean;
  resumeAvailable: boolean;
  currentSampleData: boolean;
  initializedMillis: number;
}

type Screen =
  | { kind: "loading" }
  | { kind: "blocked"; code: string }
  | ({ kind: "resume" } & Session)
  | ({ kind: "ready" } & Session);

export function App() {
  const { navigation, restartEntry, replaceLocation, officeRevision } =
    useBrowserNavigation();
  return (
    <div className="shell">
      <a
        className="skip-link"
        href="#main-content"
        onClick={(event) => {
          event.preventDefault();
          document.getElementById("main-content")?.focus();
        }}
      >
        本文へスキップ
      </a>
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true" />
          <span>出社ノート</span>
        </div>
        <span className="mode">架空データデモ</span>
      </header>
      <EntrySession
        key={navigation.revision}
        entry={navigation.entry}
        officeRevision={officeRevision}
        replaceLocation={replaceLocation}
        recheck={navigation.recheck}
        restartEntry={restartEntry}
      />
      <footer>
        <span>架空の社員を使ったデモです。</span>
        <span>実際のEntra IDやZACには接続しません。</span>
      </footer>
    </div>
  );
}

function EntrySession({
  entry,
  officeRevision,
  replaceLocation,
  recheck,
  restartEntry,
}: {
  entry: BrowserEntry;
  officeRevision: number;
  replaceLocation: ReplaceLocation;
  recheck: boolean;
  restartEntry: () => void;
}) {
  const [screen, setScreen] = useState<Screen>({ kind: "loading" });
  const [busy, setBusy] = useState(false);
  const [startingOffice, setStartingOffice] = useState(false);
  const [initialView, setInitialView] = useState<DemoStartView>("today");
  const [initializationMillis, setInitializationMillis] = useState(0);
  const [failure, setFailure] = useState<string>();
  const [resetError, setResetError] = useState<string>();
  const controllerRef = useRef<AbortController | null>(null);
  const changing = useRef(false);
  const { pendingScope, feedback, start, expectEmployee, clear, send } =
    useQrCheckIn(entry.qr, replaceLocation);

  useEffect(() => {
    const controller = new AbortController();
    controllerRef.current = controller;
    const signal = controller.signal;

    async function open() {
      let expectedLocation = window.location.href;
      const isCurrent = () =>
        !signal.aborted && window.location.href === expectedLocation;
      if (entry.access !== null) {
        await api("/demo/unlock", { ...post({ key: entry.access }), signal });
        if (!isCurrent()) return;
        const url = new URL(expectedLocation);
        const fragment = new URLSearchParams(url.hash.slice(1));
        fragment.delete("access");
        url.hash = fragment.toString();
        replaceLocation(url, window.history.state);
        expectedLocation = window.location.href;
      }
      if (entry.qr && entry.demoEmployee) {
        await api(sessionPath, {
          ...post({ employee: entry.demoEmployee }),
          signal,
        });
        if (!isCurrent()) return;
        announceBrowserSessionChange();
        const url = new URL(expectedLocation);
        url.searchParams.delete("demo");
        // Persist the requested actor before reading the shared session again.
        replaceLocation(url, { checkInEmployee: entry.demoEmployee });
        expectedLocation = window.location.href;
      }
      const { value: session } = await api<Session>(sessionPath, { signal });
      if (!isCurrent()) return;
      setInitializationMillis(session.initializedMillis);
      if (
        (session.employee !== null && !isEmployee(session.employee)) ||
        entry.invalidSelection ||
        (entry.qr?.expectedEmployee && session.employee === null)
      ) {
        clear();
        setScreen({ kind: "ready", ...session, employee: null });
        setFailure("unknown_demo_employee");
        return;
      }
      if (
        session.publicDemo === true &&
        session.resumeAvailable &&
        !entry.qr &&
        !recheck
      ) {
        setScreen({ kind: "resume", ...session });
        return;
      }
      setScreen({ kind: "ready", ...session });
      if (session.employee !== null) start(session.employee, signal);
    }

    void open().catch((error: unknown) => {
      if (!signal.aborted)
        setScreen({ kind: "blocked", code: errorCode(error) });
    });
    return () => controller.abort();
  }, [entry, clear, recheck, replaceLocation, start]);

  async function changeEmployee(
    employee: Employee | null,
    view: DemoStartView = "today",
  ) {
    const signal = controllerRef.current?.signal;
    if (
      !signal ||
      signal.aborted ||
      changing.current ||
      feedback?.kind === "sending"
    )
      return;
    changing.current = true;
    setBusy(true);
    setFailure(undefined);

    try {
      if (employee === null) clear();
      else expectEmployee(employee);

      const { value: session } = await api<Session>(sessionPath, {
        ...post({ employee }),
        signal,
      });
      if (signal.aborted) return;
      if (session.employee !== employee) {
        restartEntry();
        return;
      }
      // A shortcut can switch directly between the two example accounts.
      // Leave the previous QR receipt behind, just as on a normal sign-out.
      if (
        screen.kind === "ready" &&
        screen.employee !== null &&
        employee !== null
      )
        clear();
      announceBrowserSessionChange();
      setInitializationMillis(0);
      setInitialView(employee === null ? "today" : view);
      setScreen({ kind: "ready", ...session });
      if (employee !== null && session.employee === employee)
        start(employee, signal);
    } catch (error) {
      if (signal.aborted) return;
      const code = errorCode(error);
      if (
        screen.kind === "ready" &&
        screen.employee !== null &&
        employee !== null
      ) {
        // A lost selection reply may already have replaced the shared actor.
        clear();
        announceBrowserSessionChange();
        restartEntry();
        return;
      }
      if (code === "preview_required") setScreen({ kind: "blocked", code });
      else setFailure(code);
    } finally {
      changing.current = false;
      if (!signal.aborted) setBusy(false);
    }
  }

  async function startOfficeExperience() {
    const signal = controllerRef.current?.signal;
    if (!signal || signal.aborted || changing.current) return;
    changing.current = true;
    setStartingOffice(true);
    setFailure(undefined);
    try {
      const { value } = await api<{ qrToken: string }>(
        "/demo/experience/office-check-in",
        { ...post({}), signal },
      );
      if (signal.aborted) return;
      const target = new URL(qrPath, window.location.origin);
      target.searchParams.set("demo", "pending");
      target.hash = new URLSearchParams({ qr: value.qrToken }).toString();
      window.location.assign(target);
    } catch (error) {
      if (signal.aborted) return;
      setFailure(errorCode(error));
      changing.current = false;
      setStartingOffice(false);
    }
  }

  function resume() {
    if (screen.kind !== "resume" || changing.current) return;
    setResetError(undefined);
    setScreen({ ...screen, kind: "ready" });
  }

  async function resetDemo() {
    if (changing.current || feedback?.kind === "sending") return;
    if (
      !window.confirm(
        "このブラウザーのデモ領域を終了して初期状態に戻します。出社・出席・権限・監査・QR・送信結果は削除され、以前のQRも使えなくなります。続けますか？",
      )
    )
      return;
    changing.current = true;
    setBusy(true);
    setResetError(undefined);
    try {
      const reply = await fetch("/demo/reset", { method: "POST" }).catch(
        () => null,
      );
      if (reply && reply.status >= 400 && reply.status < 500) {
        setResetError("demo_unavailable");
        return;
      }
      // The deletion may have committed even when the reply was lost.
      // Only read the session. Never replay a reset or reuse the old dashboard.
      clear();
      setFailure(undefined);
      setScreen({ kind: "loading" });
      const current = await api<Session>(sessionPath).catch(() => null);
      const resetConfirmed = reply?.status === 204;
      if (!resetConfirmed && !current) {
        // No confirmed deletion or authenticated session. Require a fresh entry.
        setScreen({ kind: "blocked", code: "reset_check_failed" });
        announceBrowserSessionChange();
        return;
      }
      if (!resetConfirmed && current?.value.resumeAvailable) {
        const session = current.value;
        setResetError("reset_unconfirmed");
        setScreen({
          ...session,
          kind: "resume",
          employee:
            session.employee !== null && isEmployee(session.employee)
              ? session.employee
              : null,
        });
        return;
      }
      // Establish the replacement cookie before notifying other tabs when possible.
      announceBrowserSessionChange();
      restartEntry();
    } finally {
      changing.current = false;
      setBusy(false);
    }
  }

  const employee = screen.kind === "ready" ? screen.employee : null;
  const resetAccount = () => void changeEmployee(null);

  return (
    <main id="main-content" tabIndex={-1}>
      {failure && !(screen.kind === "ready" && employee === null) && (
        <Failure code={failure} />
      )}
      {resetError && <Failure code={resetError} />}
      {screen.kind === "loading" &&
        (entry.demoStart && !recheck ? (
          <PreparingDemo />
        ) : (
          <p role="status" className="card demo-loading">
            セッションを確認しています。画面を閉じずにお待ちください。
          </p>
        ))}
      {screen.kind === "blocked" && (
        <section className="card intro">
          <h1>出社ノートに接続</h1>
          <Failure
            code={screen.code}
            retry={
              [
                "connection",
                "demo_capacity",
                "demo_unavailable",
                "reset_check_failed",
              ].includes(screen.code)
                ? () => window.location.reload()
                : undefined
            }
          />
        </section>
      )}
      {screen.kind === "resume" && (
        <section
          className="card intro demo-resume"
          aria-labelledby="resume-title"
        >
          <span className="tag tag-quiet">
            このブラウザーに前回のデモがあります
          </span>
          <h1 id="resume-title">前回の続きから試しますか？</h1>
          <p>
            このブラウザーで続きから開けるのは初回起動から最長24時間です。別のブラウザーの利用者とは分離されています。
          </p>
          {!screen.currentSampleData && (
            <p className="notice notice-quiet" role="status">
              デモ内容が更新されています。現在の記録を保ったまま続けるか、初期状態に戻して新しい比較データを使えます。
            </p>
          )}
          <div className="demo-quickstart-actions">
            <button className="button" onClick={resume} disabled={busy}>
              前回の続きから開く
            </button>
            <button
              className="button button-secondary"
              disabled={busy}
              onClick={() => void resetDemo()}
            >
              初期状態から始める
            </button>
          </div>
        </section>
      )}
      {screen.kind === "ready" && employee === null && (
        <AccountChoice
          publicDemo={screen.publicDemo === true}
          qrScope={pendingScope}
          busy={busy}
          select={(selected, view) => changeEmployee(selected, view)}
          startOfficeCheckIn={() => void startOfficeExperience()}
          startingOffice={startingOffice}
          experienceError={failure}
        />
      )}
      {employee !== null && (
        <>
          <div className="identity">
            <span className="avatar avatar-small" aria-hidden="true">
              {employees[employee].initials}
            </span>
            <div>
              <span className="identity-label">利用中の架空社員</span>
              <strong>{employees[employee].name}</strong>
            </div>
            <button
              className="text-button"
              disabled={busy || feedback?.kind === "sending"}
              onClick={resetAccount}
            >
              社員を切り替える
            </button>
          </div>
          <Dashboard
            key={employee}
            employee={employee}
            managementEnabled={
              screen.kind === "ready" && screen.managementEnabled
            }
            publicDemo={screen.kind === "ready" && screen.publicDemo === true}
            switchDemoEmployee={
              screen.kind === "ready" && screen.publicDemo === true && !busy
                ? (selected) =>
                    void changeEmployee(
                      selected,
                      selected === "admin" ? "demo-delivery" : "history",
                    )
                : undefined
            }
            initialView={initialView}
            officeRevision={officeRevision}
            feedback={feedback}
            resetAccount={resetAccount}
            retryPunch={() => {
              const signal = controllerRef.current?.signal;
              if (signal) void send(signal);
            }}
          />
        </>
      )}
      {screen.kind === "ready" && screen.publicDemo === true && (
        <details className="demo-session-actions">
          <summary>デモ領域について</summary>
          {initializationMillis > 0 && employee === null && (
            <p className="notice notice-quiet" role="status">
              このデモ領域を準備しました（約
              {Math.max(1, Math.round(initializationMillis / 1000))}秒）。
            </p>
          )}
          {!screen.currentSampleData && (
            <p className="notice notice-quiet" role="status">
              以前のデモ領域を続けています。新しい比較データを使う場合は「初期状態に戻す」を選んでください。
            </p>
          )}
          <button
            className="text-button demo-reset-button"
            disabled={busy || startingOffice || feedback?.kind === "sending"}
            onClick={() => void resetDemo()}
          >
            体験を終了して初期状態に戻す
          </button>
        </details>
      )}
    </main>
  );
}
