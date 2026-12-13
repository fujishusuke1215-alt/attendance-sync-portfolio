import type { PrintableQr } from "./qrprint/qrPrintApi";

export const attendanceQrPath = "/api/v1/admin/attendance-qr";

export type AttendanceQrState = {
  current: PrintableQr | null;
};

export type AttendanceQrAudit = {
  entries: {
    id: string;
    actorId: string;
    actorName: string | null;
    occurredAt: string;
    action: "issue" | "rotate";
    outcome: "changed" | "denied" | "conflict";
    revision: string | null;
  }[];
};
