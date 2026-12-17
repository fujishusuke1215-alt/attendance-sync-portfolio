export const attendanceQrPath = "/api/v1/admin/attendance-qr";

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
