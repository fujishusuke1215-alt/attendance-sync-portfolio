import { useCallback, useEffect, useRef, useState } from "react";
import { api, errorCode, post } from "./api";
import { Dashboard } from "./Dashboard";
import { AccountChoice } from "./identity/AccountChoice";
import { employees, isEmployee, type Employee } from "./identity/demoAccounts";
import { Failure } from "./Failure";
import {
  eventQrPath,
  qrPath,
  useQrCheckIn,
  type QrEntry,
  type ReplaceLocation,
} from "./checkin/useQrCheckIn";

const sessionPath = "/demo/session";

interface Session {
  employee: Employee | null;
  managementEnabled: boolean;
  publicDemo?: boolean;
}

type Screen =
  | { kind: "loading" }
  | { kind: "blocked"; code: string }
  | ({ kind: "ready" } & Session);

function readEntry() {
  const fragment = new URLSearchParams(window.location.hash.slice(1));
  const tokens = fragment.getAll("qr");
  const occurrences = fragment.getAll("occurrence");
  const employee = window.history.state?.checkInEmployee;
  const identity = {
    token: tokens.length === 1 ? tokens[0] : "",
    expectedEmployee: isEmployee(employee) ? employee : null,
  };
  let qr: QrEntry | null = null;
  if (window.location.pathname === qrPath)
    qr = { scope: "office", ...identity };
  if (window.location.pathname === eventQrPath)
    qr = {
      scope: "event",
      occurrenceId: occurrences.length === 1 ? occurrences[0] : "",
      ...identity,
    };
  const requested = new URLSearchParams(window.location.search).get("demo");
  const demoEmployee = qr && isEmployee(requested) ? requested : null;
  return { access: fragment.get("access"), qr, demoEmployee };
}

export function App() {
  const currentLocation = useRef(window.location.href);
  const [navigation, setNavigation] = useState(() => ({
    entry: readEntry(),
    revision: 0,
  }));
  const replaceLocation: ReplaceLocation = useCallback((url, state = null) => {
    window.history.replaceState(state, "", url);
    currentLocation.current = window.location.href;
  }, []);

  useEffect(() => {
    function navigate() {
      if (currentLocation.current === window.location.href) return;
      currentLocation.current = window.location.href;
      const entry = readEntry();
      setNavigation(({ revision }) => ({ entry, revision: revision + 1 }));
    }
    window.addEventListener("hashchange", navigate);
    window.addEventListener("popstate", navigate);
    return () => {
      window.removeEventListener("hashchange", navigate);
      window.removeEventListener("popstate", navigate);
    };
  }, []);

  return (
    <div className="shell">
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
        replaceLocation={replaceLocation}
      />
      <footer>
        架空の社員を選ぶデモです。実Entra ID・実ZACには接続しません。
      </footer>
    </div>
  );
}

function EntrySession({
  entry,
  replaceLocation,
}: {
  entry: ReturnType<typeof readEntry>;
  replaceLocation: ReplaceLocation;
}) {
  const [screen, setScreen] = useState<Screen>({ kind: "loading" });
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<string>();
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
        const url = new URL(expectedLocation);
        url.searchParams.delete("demo");
        replaceLocation(url, window.history.state);
        expectedLocation = window.location.href;
      }
      const { value: session } = await api<Session>(sessionPath, {
        signal,
      });
      if (!isCurrent()) return;
      setScreen({ kind: "ready", ...session });
      if (session.employee !== null) start(session.employee, signal);
    }

    void open().catch((error: unknown) => {
      if (!signal.aborted)
        setScreen({ kind: "blocked", code: errorCode(error) });
    });
    return () => controller.abort();
  }, [entry.access, entry.demoEmployee, replaceLocation, start]);

  async function changeEmployee(employee: Employee | null) {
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
      setScreen({ kind: "ready", ...session });
      if (employee !== null && session.employee === employee)
        start(employee, signal);
    } catch (error) {
      if (signal.aborted) return;
      const code = errorCode(error);
      if (code === "preview_required") setScreen({ kind: "blocked", code });
      else setFailure(code);
    } finally {
      changing.current = false;
      if (!signal.aborted) setBusy(false);
    }
  }

  const employee = screen.kind === "ready" ? screen.employee : null;
  const resetAccount = () => void changeEmployee(null);

  return (
    <main id="main-content">
      {failure && <Failure code={failure} />}
      {screen.kind === "loading" && (
        <p role="status" className="card">
          開発デモを読み込んでいます。
        </p>
      )}
      {screen.kind === "blocked" && (
        <section className="card intro">
          <h1>開発デモに接続</h1>
          <Failure
            code={screen.code}
            retry={
              screen.code === "connection"
                ? () => window.location.reload()
                : undefined
            }
          />
        </section>
      )}
      {screen.kind === "ready" && employee === null && (
        <AccountChoice
          qrScope={pendingScope}
          busy={busy}
          select={changeEmployee}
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
            feedback={feedback}
            resetAccount={resetAccount}
            retryPunch={() => {
              const signal = controllerRef.current?.signal;
              if (signal) void send(signal);
            }}
          />
        </>
      )}
    </main>
  );
}
