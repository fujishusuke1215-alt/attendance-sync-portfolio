import { useCallback } from "react";
import { ApiError, employeeApi } from "../../api";
import { useRequest } from "../../useResource";
import { createPrintableQr } from "./qrPresentation.mjs";
import type { Employee } from "../../identity/demoAccounts";
import type { PrintLimits, QrGrid, QrPrintDesign } from "./qrPrintLayout";

export type PrintableQr = {
  revision: string;
  issuedAt: string;
  image: string;
  url: string;
  grid: QrGrid;
};

export type PrintDesignState = {
  design: QrPrintDesign;
  revision: string;
  limits: PrintLimits;
};

export const printDesignPath = (qrPath: string) => qrPath + "/print-design";

type IssuedQr = Pick<PrintableQr, "revision" | "issuedAt"> & { token: string };

async function loadQrStatus<Details extends object>(
  path: string,
  employee: Employee,
  signal: AbortSignal,
) {
  // The preview gateway has already rendered the QR for its LAN origin.
  const { value } = await employeeApi<
    Details & {
      occurrence?: { id: string };
      current: IssuedQr | PrintableQr | null;
    }
  >(path, employee, { signal });
  const issued = value.current;
  const current =
    issued && "token" in issued
      ? await createPrintableQr(
          window.location.origin,
          issued,
          value.occurrence?.id,
        )
      : issued;
  return { ...value, current };
}

export function useQrStatus<Details extends object = object>(
  path: string,
  employee: Employee,
) {
  const load = useCallback(
    (signal: AbortSignal) => loadQrStatus<Details>(path, employee, signal),
    [path, employee],
  );
  return useRequest(load);
}

export function openQrForDemo(url: string, employee: Employee) {
  // The printed QR can point at the LAN gateway. PC shortcuts must stay in this session.
  const source = new URL(url);
  const target = new URL(window.location.origin);
  target.pathname = source.pathname;
  target.hash = source.hash;
  target.searchParams.set("demo", employee);
  window.open(target.href, "_blank", "noopener,noreferrer");
}

export async function readCurrentQr(
  purpose: "image" | "poster",
  path: string,
  employee: Employee,
  signal: AbortSignal,
) {
  const { current, canModify } = await loadQrStatus<{ canModify?: boolean }>(
    path,
    employee,
    signal,
  );
  if (purpose === "poster" && canModify === false)
    throw new ApiError("event_occurrence_ended");
  if (!current) throw new ApiError("qr_print_unissued");
  return current;
}

export function downloadImage(url: string, name: string) {
  const link = document.createElement("a");
  link.href = url;
  link.download = name;
  document.body.append(link);
  try {
    link.click();
  } finally {
    link.remove();
  }
}
