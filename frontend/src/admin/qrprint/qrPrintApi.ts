import { ApiError, employeeApi } from "../../api";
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

export async function readCurrentQr(
  path: string,
  employee: Employee,
  signal: AbortSignal,
) {
  const { value } = await employeeApi<{ current: PrintableQr | null }>(
    path,
    employee,
    { signal },
  );
  if (!value.current) throw new ApiError("qr_print_unissued");
  return value.current;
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
