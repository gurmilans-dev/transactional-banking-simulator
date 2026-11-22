// Dates as the bank's customers read them: always in Europe/Rome, whatever the browser's time zone
// (domain model §5: the calendar month of a movement is the Italian one).

const ZONE = 'Europe/Rome';

const monthKeyFormat = new Intl.DateTimeFormat('en-CA', { timeZone: ZONE, year: 'numeric', month: '2-digit' });
const dateTimeFormat = new Intl.DateTimeFormat('it-IT', { timeZone: ZONE, day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
const dateFormat = new Intl.DateTimeFormat('it-IT', { timeZone: ZONE, day: 'numeric', month: 'short', year: 'numeric' });
const longDateFormat = new Intl.DateTimeFormat('it-IT', { timeZone: ZONE, weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
const monthNameFormat = new Intl.DateTimeFormat('it-IT', { timeZone: ZONE, month: 'long', year: 'numeric' });
const timeFormat = new Intl.DateTimeFormat('it-IT', { timeZone: ZONE, hour: '2-digit', minute: '2-digit' });
const hourFormat = new Intl.DateTimeFormat('en-GB', { timeZone: ZONE, hour: '2-digit', hourCycle: 'h23' });

/** "2026-11" for an instant, by the Italian calendar: 23:30 UTC on 31 October is already November. */
export function romeMonthKey(instant: Date): string {
  const parts = monthKeyFormat.formatToParts(instant);
  const year = parts.find((part) => part.type === 'year')?.value ?? '';
  const month = parts.find((part) => part.type === 'month')?.value ?? '';
  return `${year}-${month}`;
}

export function formatDateTime(iso: string): string {
  return dateTimeFormat.format(new Date(iso));
}

export function formatDate(iso: string): string {
  return dateFormat.format(new Date(iso));
}

export function formatLongDate(instant: Date): string {
  return longDateFormat.format(instant);
}

/** "novembre 2026" */
export function formatMonthName(instant: Date): string {
  return monthNameFormat.format(instant);
}

export function formatTime(instant: Date): string {
  return timeFormat.format(instant);
}

/** The greeting for the time of day in Italy. */
export function greeting(instant: Date): string {
  const hour = Number(hourFormat.format(instant));
  if (hour < 5) return 'Buonanotte';
  if (hour < 13) return 'Buongiorno';
  if (hour < 18) return 'Buon pomeriggio';
  return 'Buonasera';
}
