export const eventAttendancePath = "/api/v1/me/event-attendances";

export type EventReceipt = {
  occurrenceId: string;
  occurrenceName: string;
  seriesName: string;
  attendanceDate: string;
  recordedAt: string;
};
