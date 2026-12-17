export const eventQrPath = (occurrenceId: string) =>
  `/api/v1/admin/event-occurrences/${occurrenceId}/qr`;

export type EventQrDetails = {
  occurrence: {
    id: string;
    name: string;
    seriesName: string;
    startDate: string;
    endDate: string;
  };
  canModify: boolean;
  canCheckIn: boolean;
};
