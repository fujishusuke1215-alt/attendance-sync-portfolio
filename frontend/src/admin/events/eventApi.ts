export const eventsPath = "/api/v1/admin/events";
const eventOccurrencePath = "/api/v1/admin/event-occurrences/";
const eventSeriesPath = "/api/v1/admin/event-series/";
export const hiddenOccurrencesPath = eventOccurrencePath + "hidden";
export const hiddenSeriesPath = eventSeriesPath + "hidden";

export type VisibilityTarget =
  | ({ kind: "occurrence" } & Pick<
      Occurrence,
      "id" | "name" | "occurrenceNumber"
    >)
  | ({ kind: "series" } & Pick<Series, "id" | "name">);

export function visibilityPath(target: VisibilityTarget, hide: boolean) {
  const path = target.kind === "series" ? eventSeriesPath : eventOccurrencePath;
  return path + encodeURIComponent(target.id) + (hide ? "/hide" : "/restore");
}

export function addOccurrencePath(seriesId: string) {
  return eventSeriesPath + encodeURIComponent(seriesId) + "/events";
}

export type EventInput = { name: string; startDate: string; endDate?: string };

export type Occurrence = {
  id: string;
  name: string;
  startDate: string;
  endDate: string;
  occurrenceNumber: number;
  editRevision: string;
  state: "upcoming" | "in_progress" | "ended";
};

export type Series = {
  id: string;
  name: string;
  editRevision: string;
  occurrences: Occurrence[];
};

export type EventList = { series: Series[] };

export type EventEditTarget =
  | ({ kind: "series" } & Pick<Series, "id" | "name" | "editRevision">)
  | ({ kind: "occurrence" } & Occurrence);

export function editEventPath(target: EventEditTarget) {
  const path = target.kind === "series" ? eventSeriesPath : eventOccurrencePath;
  return path + encodeURIComponent(target.id);
}

export type HiddenOccurrence = Omit<Occurrence, "state" | "editRevision"> & {
  seriesName: string;
  hiddenAt: string;
};

export type HiddenSeries = Pick<Series, "id" | "name"> & { hiddenAt: string };
