// Calendar dates as a person types them, before the API reads them.

/** The date as `YYYY-MM-DD` when it is a day of the calendar, else null. */
export function calendarDay(text: string): { year: number; month: number; day: number } | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text);
  if (!match) return null;
  const [year, month, day] = match.slice(1).map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? { year, month, day } : null;
}

/** So many years after `today`, on the last day of the month when that day does not exist, as the API counts. */
export function yearsAfter(today: string, years: number): string {
  const { year, month, day } = calendarDay(today)!;
  const last = new Date(Date.UTC(year + years, month, 0)).getUTCDate();
  return `${year + years}-${String(month).padStart(2, "0")}-${String(Math.min(day, last)).padStart(2, "0")}`;
}
