// Labels of the analytics: months and shares, in Italian.

const monthLong = new Intl.DateTimeFormat('it-IT', { month: 'long', year: 'numeric', timeZone: 'UTC' });
const monthShort = new Intl.DateTimeFormat('it-IT', { month: 'short', timeZone: 'UTC' });
const percent = new Intl.NumberFormat('it-IT', { style: 'percent', minimumFractionDigits: 1, maximumFractionDigits: 1 });
const euroWhole = new Intl.NumberFormat('it-IT', { style: 'currency', currency: 'EUR', maximumFractionDigits: 0, useGrouping: 'always' });

function middleOf(month: string): Date {
  const [year = 1970, number = 1] = month.split('-').map(Number);
  return new Date(Date.UTC(year, number - 1, 15));
}

/** "2026-11" → "novembre 2026" */
export function monthLabel(month: string): string {
  return monthLong.format(middleOf(month));
}

/** "2026-11" → "nov" */
export function monthShortLabel(month: string): string {
  return monthShort.format(middleOf(month)).replace('.', '');
}

/** "0.5645" → "56,5 %": formatted from the decimal string the API sends, no rounding of money involved. */
export function shareLabel(share: string): string {
  return percent.format(share as `${number}`);
}

/** An axis label: whole euros, "2.500 €". Only for chart axes; amounts are always shown with cents. */
export function axisLabel(cents: number): string {
  return euroWhole.format(cents / 100);
}
