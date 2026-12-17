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
  const load = useCallback(
    async (signal: AbortSignal) =>
      (await employeeApi<T>(path, employee, { signal })).value,
    [path, employee],
  );
  return useRequest(load, onAccessDenied);
}

export function useRequest<T>(
  load: (signal: AbortSignal) => Promise<T>,
  onAccessDenied?: () => void,
) {
  const [attempt, setAttempt] = useState(0);
  // Never render the preceding employee, date or QR while the new effect starts.
  const [response, setResponse] = useState<{
    load: typeof load;
    attempt: number;
    resource: Remote<T>;
  }>();
  const resource: Remote<T> =
    response?.load === load && response.attempt === attempt
      ? response.resource
      : { kind: "loading" };
  useEffect(() => {
    const controller = new AbortController();
    const signal = controller.signal;
    void load(signal)
      .then((value) => {
        if (!signal.aborted)
          setResponse({ load, attempt, resource: { kind: "success", value } });
      })
      .catch((error: unknown) => {
        if (signal.aborted) return;
        const code = errorCode(error);
        setResponse({ load, attempt, resource: { kind: "error", code } });
        if (code === "access_denied") onAccessDenied?.();
      });
    return () => controller.abort();
  }, [load, attempt, onAccessDenied]);
  const retry = useCallback(() => {
    setAttempt((count) => count + 1);
  }, []);
  // Distinguish a refresh of this exact request from a first load or a change of actor.
  const refreshing =
    response?.load === load &&
    response.attempt !== attempt &&
    response.resource.kind === "success";
  return { resource, retry, refreshing };
}
