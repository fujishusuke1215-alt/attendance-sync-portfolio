import type { Employee } from "./identity/demoAccounts";

export class ApiError extends Error {
  constructor(
    readonly code: string,
    readonly details?: unknown,
    readonly status?: number,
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
      response.status,
    );
  }
  return response;
}

export async function api<T>(
  path: string,
  options: RequestInit = {},
): Promise<{ value: T; status: number }> {
  const response = await request(path, options);
  return { value: (await response.json()) as T, status: response.status };
}

export function post(body: object): RequestInit {
  return { method: "POST", body: JSON.stringify(body) };
}

export function errorCode(error: unknown): string {
  return error instanceof ApiError ? error.code : "connection";
}

// A missing or unusable reply does not establish whether a write committed.
export function isWriteUnconfirmed(code: string) {
  return [
    "connection",
    "unexpected",
    "database_unavailable",
    "storage_error",
    "demo_unavailable",
    "service_unavailable",
  ].includes(code);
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
