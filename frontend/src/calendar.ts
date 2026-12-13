const tokyo = "Asia/Tokyo";
const clock = new Intl.DateTimeFormat("ja-JP", {
  timeZone: tokyo,
  hourCycle: "h23",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
});
const fullDate = new Intl.DateTimeFormat("ja-JP", {
  timeZone: tokyo,
  year: "numeric",
  month: "long",
  day: "numeric",
  weekday: "short",
});
const dayKey = new Intl.DateTimeFormat("sv-SE", {
  timeZone: tokyo,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
});

export function tokyoDate(at = new Date()): string {
  return dayKey.format(at);
}

export function tokyoMonth(): string {
  return tokyoDate().slice(0, 7);
}

export function monthLabel(month: string): string {
  return Number(month.slice(0, 4)) + "年" + Number(month.slice(5)) + "月";
}

export function shiftMonth(month: string, step: -1 | 1): string {
  const date = new Date(month + "-01T00:00:00Z");
  date.setUTCMonth(date.getUTCMonth() + step);
  return date.toISOString().slice(0, 7);
}

export function dateLabel(date: string): string {
  return fullDate.format(new Date(date + "T00:00:00Z"));
}

export function timeLabel(instant: string): string {
  return clock.format(new Date(instant));
}
