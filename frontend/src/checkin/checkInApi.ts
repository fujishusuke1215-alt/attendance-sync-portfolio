export const checkInsPath = "/api/v1/me/check-ins";

export interface CheckIn {
  date: string;
  checkedAt: string;
}

export type Today =
  | { date: string; status: "not_yet"; checkedAt: null }
  | { date: string; status: "checked_in"; checkedAt: string };

export interface MonthHistory {
  month: string;
  items: CheckIn[];
}
