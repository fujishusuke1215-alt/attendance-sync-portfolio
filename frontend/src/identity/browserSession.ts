import { useCallback, useEffect, useRef, useState } from "react";
import { subscribeSessionChanges } from "./sessionChanges";
import { isEmployee } from "./demoAccounts";
import {
  eventQrPath,
  qrPath,
  type QrEntry,
  type ReplaceLocation,
} from "../checkin/useQrCheckIn";

const startPath = "/demo/start";

export type BrowserEntry = ReturnType<typeof readEntry>;

function readEntry() {
  const fragment = new URLSearchParams(window.location.hash.slice(1));
  const tokens = fragment.getAll("qr");
  const occurrences = fragment.getAll("occurrence");
  const employee = window.history.state?.checkInEmployee;
  const requested = new URLSearchParams(window.location.search).get("demo");
  const demoEmployee = isEmployee(requested) ? requested : null;
  const identity = {
    token: tokens.length === 1 ? tokens[0] : "",
    expectedEmployee: demoEmployee ?? (isEmployee(employee) ? employee : null),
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

  return {
    demoStart: window.location.pathname === startPath,
    access: fragment.get("access"),
    qr,
    demoEmployee,
    invalidSelection:
      qr !== null && requested !== null && demoEmployee === null,
  };
}

export function useBrowserNavigation() {
  const [officeRevision, setOfficeRevision] = useState(0);
  const currentLocation = useRef(window.location.href);
  const [navigation, setNavigation] = useState(() => ({
    entry: readEntry(),
    revision: 0,
    recheck: false,
  }));
  const restartEntry = useCallback(() => {
    window.history.replaceState(null, "", startPath);
    currentLocation.current = window.location.href;
    setNavigation(({ revision }) => ({
      entry: readEntry(),
      revision: revision + 1,
      recheck: true,
    }));
  }, []);
  const replaceLocation: ReplaceLocation = useCallback((url, state = null) => {
    window.history.replaceState(state, "", url);
    currentLocation.current = window.location.href;
  }, []);

  useEffect(() => {
    function navigate() {
      if (currentLocation.current === window.location.href) return;
      currentLocation.current = window.location.href;
      const entry = readEntry();
      setNavigation(({ revision }) => ({
        entry,
        revision: revision + 1,
        recheck: false,
      }));
    }
    window.addEventListener("hashchange", navigate);
    window.addEventListener("popstate", navigate);
    return () => {
      window.removeEventListener("hashchange", navigate);
      window.removeEventListener("popstate", navigate);
    };
  }, []);

  useEffect(
    () =>
      subscribeSessionChanges((kind) => {
        // A receipt can finish after the opener loaded today's state. Keep unsaved forms.
        if (kind === "office") setOfficeRevision((value) => value + 1);
        // Switching identity must instead cancel all requests and discard the old controls.
        else restartEntry();
      }),
    [restartEntry],
  );

  return { navigation, restartEntry, replaceLocation, officeRevision };
}
