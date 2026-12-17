const browserChannelName = "attendance-demo-session";
const browserStorageKey = "attendance-demo-session-change";
const browserTabId =
  typeof crypto.randomUUID === "function"
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random()}`;

export function announceBrowserSessionChange(
  kind: "identity" | "office" = "identity",
) {
  const message = {
    id:
      typeof crypto.randomUUID === "function"
        ? crypto.randomUUID()
        : `${browserTabId}-${Date.now()}-${Math.random()}`,
    source: browserTabId,
    kind,
  };
  try {
    localStorage.setItem(browserStorageKey, JSON.stringify(message));
  } catch {
    // BroadcastChannel remains available when storage is blocked.
  }
  if ("BroadcastChannel" in window) {
    const channel = new BroadcastChannel(browserChannelName);
    channel.postMessage(message);
    channel.close();
  }
}

export function subscribeSessionChanges(
  onChange: (kind: "identity" | "office") => void,
) {
  const recent = new Set<string>();
  const returnToEntry = (message: {
    id?: string;
    source?: string;
    kind?: string;
  }) => {
    if (
      typeof message?.id !== "string" ||
      message.source === browserTabId ||
      recent.has(message.id)
    )
      return;
    recent.add(message.id);
    if (recent.size > 20) recent.delete(recent.values().next().value!);
    if (message.kind === "office") onChange("office");
    else if (message.kind === "identity" || message.kind === undefined)
      onChange("identity");
  };
  const onStorage = (event: StorageEvent) => {
    if (event.key !== browserStorageKey || !event.newValue) return;
    try {
      returnToEntry(JSON.parse(event.newValue));
    } catch {
      /* Ignore invalid messages. */
    }
  };
  window.addEventListener("storage", onStorage);
  if ("BroadcastChannel" in window) {
    const channel = new BroadcastChannel(browserChannelName);
    channel.onmessage = (
      event: MessageEvent<{ id?: string; source?: string; kind?: string }>,
    ) => {
      if (event.data) returnToEntry(event.data);
    };
    return () => {
      window.removeEventListener("storage", onStorage);
      channel.close();
    };
  }
  return () => window.removeEventListener("storage", onStorage);
}
