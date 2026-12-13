import type { PrintableQr } from "../qrprint/qrPrintApi";

export const eventQrPath = (occurrenceId: string) =>
  `/api/v1/admin/event-occurrences/${occurrenceId}/qr`;

export type EventQrState = {
  occurrence: {
    id: string;
    name: string;
    seriesName: string;
    startDate: string;
    endDate: string;
  };
  canModify: boolean;
  current: PrintableQr | null;
};
