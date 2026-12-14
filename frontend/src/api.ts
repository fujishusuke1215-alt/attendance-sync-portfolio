import type { Employee } from "./identity/demoAccounts";
import QRCode from "qrcode";

export class ApiError extends Error {
  constructor(
    readonly code: string,
    readonly details?: unknown,
  ) {
    super(code);
  }
}

async function request(
  path: string,
  options: RequestInit = {},
): Promise<Response> {
  const headers = new Headers(options.headers);
  if (options.body && !headers.has("Content-Type"))
    headers.set("Content-Type", "application/json");
  const response = await fetch(path, {
    ...options,
    credentials: "same-origin",
    headers,
  });
  if (!response.ok) {
    const value = await response.json().catch(() => null);
    throw new ApiError(
      typeof value?.code === "string" ? value.code : "unexpected",
      value,
    );
  }
  return response;
}

export async function api<T>(
  path: string,
  options: RequestInit = {},
): Promise<{ value: T; status: number }> {
  const response = await request(path, options);
  const value = (await response.json()) as T;
  return {
    value: (await addQrPresentation(path, value)) as T,
    status: response.status,
  };
}

async function addQrPresentation(path: string, value: unknown) {
  const state = value as {
    current?: {
      revision: string;
      issuedAt: string;
      token?: string;
      image?: string;
    } | null;
  } | null;
  const current = state?.current;
  if (!current?.token || current.image) return value;

  const occurrence = path.match(
    /^\/api\/v1\/admin\/event-occurrences\/([0-9a-f-]{36})\/qr$/i,
  );
  const link = new URL(
    occurrence ? "/qr-event" : "/qr-check-in",
    window.location.origin,
  );
  const values = new URLSearchParams({ qr: current.token });
  if (occurrence) values.set("occurrence", occurrence[1]);
  link.hash = values.toString();
  const qr = QRCode.create(link.href, { errorCorrectionLevel: "M" }).modules;
  const image = await QRCode.toDataURL(link.href, {
    width: 540,
    margin: 4,
    errorCorrectionLevel: "M",
  });
  return {
    ...state,
    current: {
      revision: current.revision,
      issuedAt: current.issuedAt,
      url: link.href,
      image,
      grid: {
        size: qr.size,
        cells: Array.from(qr.data, (cell) => (cell ? "1" : "0")).join(""),
      },
    },
  };
}

export function post(body: object): RequestInit {
  return { method: "POST", body: JSON.stringify(body) };
}

export function errorCode(error: unknown): string {
  return error instanceof ApiError ? error.code : "connection";
}

export function employeeApi<T>(
  path: string,
  employee: Employee,
  options: RequestInit = {},
) {
  return api<T>(path, employeeOptions(employee, options));
}

export function employeeResponse(
  path: string,
  employee: Employee,
  options: RequestInit = {},
) {
  return request(path, employeeOptions(employee, options));
}

function employeeOptions(
  employee: Employee,
  options: RequestInit,
): RequestInit {
  const headers = new Headers(options.headers);
  headers.set("X-Demo-Employee", employee);
  return { ...options, headers };
}
