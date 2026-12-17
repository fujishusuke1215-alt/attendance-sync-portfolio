export const eventAttendanceViewPath = "/api/v1/event-attendance";

export interface EventAttendee {
  employeeId: string;
  displayName: string;
  departments: string[];
  recordedAt: string;
}

export interface DailyEvent {
  occurrenceId: string;
  occurrenceName: string;
  seriesName: string;
  attendees: EventAttendee[];
}

export interface EventOccurrence {
  id: string;
  name: string;
  startDate: string;
  endDate: string;
  todayAttendeeCount: number;
}

export interface EventSeriesSummary {
  id: string;
  name: string;
}

export interface EventSeries extends EventSeriesSummary {
  occurrences: EventOccurrence[];
}

export interface EventCatalog {
  today: string;
  series: EventSeries[];
  hiddenSeries: EventSeriesSummary[];
}

export interface EventDay {
  date: string;
  event: DailyEvent;
}

export interface EventSelectionState {
  seriesId?: string;
  occurrenceId?: string;
  date?: string;
  order?: string;
}
