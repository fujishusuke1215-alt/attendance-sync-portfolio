import { announceBrowserSessionChange } from "../identity/sessionChanges";
import { useCallback, useRef, useState } from "react";
import { employeeApi, errorCode, post } from "../api";
import { tokyoDate } from "../calendar";
import type { Employee } from "../identity/demoAccounts";
import { checkInsPath, type CheckIn } from "./checkInApi";
import { eventAttendancePath, type EventReceipt } from "./eventAttendanceApi";

export const qrPath = "/qr-check-in";
export const eventQrPath = "/qr-event";

type Target = { scope: "office" } | { scope: "event"; occurrenceId: string };
export type QrEntry = Target & {
  token: string;
  expectedEmployee: Employee | null;
};
export type ReplaceLocation = (
  url: string | URL,
  state?: object | null,
) => void;
type Feedback<Scope, Record> = { scope: Scope } & (
  | { kind: "sending" }
  | { kind: "created" | "existing"; record: Record }
  | { kind: "error"; code: string; canRetry: boolean }
);
export type CheckInFeedback = Feedback<"office", CheckIn>;
export type EventFeedback = Feedback<"event", EventReceipt>;
export type QrFeedback = CheckInFeedback | EventFeedback;

const qrPattern = /^[A-Za-z0-9_-]{22}$/;
const retryableCodes = new Set([
  "connection",
  "service_unavailable",
  "demo_unavailable",
  "database_unavailable",
]);

export function useQrCheckIn(
  entry: QrEntry | null,
  replaceLocation: ReplaceLocation,
) {
  const pending = useRef(entry);
  const attempt = useRef<
    | (Target & {
        token: string;
        employee: Employee;
        sending: boolean;
        attemptedOn?: string;
      })
    | null
  >(null);
  const [pendingScope, setPendingScope] = useState<QrEntry["scope"] | null>(
    entry?.scope ?? null,
  );
  const [feedback, setFeedback] = useState<QrFeedback>();

  const consume = useCallback(() => {
    pending.current = null;
    setPendingScope(null);
    replaceLocation("/");
  }, [replaceLocation]);

  const send = useCallback(async (signal: AbortSignal) => {
    const submission = attempt.current;
    if (!submission || submission.sending || signal.aborted) return;
    // A retry is not a fresh scan. Only the server can choose the actual receipt time.
    const today = tokyoDate();
    if (submission.attemptedOn && submission.attemptedOn !== today) {
      attempt.current = null;
      setFeedback({
        scope: submission.scope,
        kind: "error",
        code:
          submission.scope === "office"
            ? "office_retry_expired"
            : "event_retry_expired",
        canRetry: false,
      });
      return;
    }
    submission.attemptedOn = today;
    submission.sending = true;
    setFeedback({ kind: "sending", scope: submission.scope });

    const controller = new AbortController();
    const cancel = () => controller.abort();
    const timer = window.setTimeout(cancel, 10000);
    signal.addEventListener("abort", cancel, { once: true });
    const isCurrent = () => !signal.aborted && attempt.current === submission;
    try {
      if (submission.scope === "event") {
        const response = await employeeApi<EventReceipt>(
          eventAttendancePath,
          submission.employee,
          {
            ...post({
              occurrenceId: submission.occurrenceId,
              qrToken: submission.token,
            }),
            signal: controller.signal,
          },
        );
        if (isCurrent())
          setFeedback({
            scope: "event",
            kind: response.status === 201 ? "created" : "existing",
            record: response.value,
          });
      } else {
        const response = await employeeApi<CheckIn>(
          checkInsPath,
          submission.employee,
          {
            ...post({ qrToken: submission.token }),
            signal: controller.signal,
          },
        );
        if (isCurrent()) {
          announceBrowserSessionChange("office");
          setFeedback({
            scope: "office",
            kind: response.status === 201 ? "created" : "existing",
            record: response.value,
          });
        }
      }
    } catch (error) {
      const code = errorCode(error);
      if (isCurrent())
        setFeedback({
          scope: submission.scope,
          kind: "error",
          code,
          canRetry: retryableCodes.has(code),
        });
    } finally {
      window.clearTimeout(timer);
      signal.removeEventListener("abort", cancel);
      submission.sending = false;
    }
  }, []);

  const start = useCallback(
    (employee: Employee, signal: AbortSignal) => {
      const qr = pending.current;
      if (!qr || signal.aborted) return;
      const expectedPath = qr.scope === "event" ? eventQrPath : qrPath;
      if (window.location.pathname !== expectedPath) return;

      // A refresh or history visit must never create a new submission from this scan.
      consume();
      if (qr.expectedEmployee !== null && qr.expectedEmployee !== employee) {
        setFeedback({
          scope: qr.scope,
          kind: "error",
          code: "authentication_required",
          canRetry: false,
        });
        return;
      }
      if (
        !qrPattern.test(qr.token) ||
        (qr.scope === "event" && !qr.occurrenceId)
      ) {
        setFeedback({
          scope: qr.scope,
          kind: "error",
          code: "invalid_qr_format",
          canRetry: false,
        });
        return;
      }
      attempt.current = { ...qr, employee, sending: false };
      void send(signal);
    },
    [consume, send],
  );

  function expectEmployee(employee: Employee) {
    if (!pending.current) return;
    pending.current = { ...pending.current, expectedEmployee: employee };
    // The chosen identity survives a reload during login without storing a second copy of the QR.
    replaceLocation(window.location.href, { checkInEmployee: employee });
  }

  const clear = useCallback(() => {
    if (pending.current) consume();
    attempt.current = null;
    setFeedback(undefined);
  }, [consume]);

  return { pendingScope, feedback, start, expectEmployee, clear, send };
}
