import { useCallback, useEffect, useState } from "react";
import { employeeApi, errorCode } from "./api";
import type { Employee } from "./identity/demoAccounts";

type Remote<T> =
  | { kind: "loading" }
  | { kind: "success"; value: T }
  | { kind: "error"; code: string };

export function useResource<T>(
  path: string,
  employee: Employee,
  onAccessDenied?: () => void,
) {
  const [attempt, setAttempt] = useState(0);
  const [resource, setResource] = useState<Remote<T>>({ kind: "loading" });
  useEffect(() => {
    const controller = new AbortController();
    const signal = controller.signal;
    void employeeApi<T>(path, employee, { signal })
      .then(({ value }) => {
        if (!signal.aborted) setResource({ kind: "success", value });
      })
      .catch((error: unknown) => {
        if (signal.aborted) return;
        const code = errorCode(error);
        setResource({ kind: "error", code });
        if (code === "access_denied") onAccessDenied?.();
      });
    return () => controller.abort();
  }, [path, employee, attempt, onAccessDenied]);
  const retry = useCallback(() => {
    setResource({ kind: "loading" });
    setAttempt((count) => count + 1);
  }, []);
  return { resource, retry };
}
