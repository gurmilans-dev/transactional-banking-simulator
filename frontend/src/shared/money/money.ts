// Money in the browser (domain model §5, API §10.1): never a JS number. Amounts travel as decimal
// strings ("125.50") and are compared or summed as BigInt minor units.

export interface Money {
  amount: string;
  currency: string;
}

export type ParsedAmount =
  | { ok: true; minor: bigint; amount: string }
  | { ok: false; reason: 'format' | 'scale' | 'zero' };

/**
 * Parses what a user typed: digits, and an optional dot or comma with decimals. Never rounds:
 * "10,005" in euro is a 'scale' error, not 10.01.
 */
export function parseAmount(input: string, decimals = 2): ParsedAmount {
  const text = input.trim().replace(',', '.');
  if (!/^\d{1,15}(\.\d+)?$/.test(text)) {
    return { ok: false, reason: 'format' };
  }
  const [integerPart = '0', fraction = ''] = text.split('.');
  if (fraction.length > decimals) {
    return { ok: false, reason: 'scale' };
  }
  const paddedFraction = fraction.padEnd(decimals, '0');
  const minor = BigInt(integerPart) * 10n ** BigInt(decimals) + BigInt(paddedFraction || '0');
  if (minor === 0n) {
    return { ok: false, reason: 'zero' };
  }
  const integer = BigInt(integerPart).toString();
  return { ok: true, minor, amount: decimals > 0 ? `${integer}.${paddedFraction}` : integer };
}

const formatters = new Map<string, Intl.NumberFormat>();

/**
 * The Italian format of an amount in a currency. Grouping is always on: a bank writes "1.248,46 €",
 * while the locale alone would leave four-digit numbers ungrouped ("1248,46 €").
 */
export function moneyFormatter(currency: string): Intl.NumberFormat {
  let formatter = formatters.get(currency);
  if (!formatter) {
    formatter = new Intl.NumberFormat('it-IT', { style: 'currency', currency, useGrouping: 'always' });
    formatters.set(currency, formatter);
  }
  return formatter;
}

/** "1248.50" EUR → "1.248,50 €": Intl.NumberFormat formats the decimal string exactly, with no float. */
export function formatMoney(money: Money): string {
  return moneyFormatter(money.currency).format(money.amount as `${number}`);
}

/** The decimal string of an amount in minor units (-1230n → "-12.30"): the inverse of toMinor. */
export function fromMinor(minor: bigint, decimals = 2): string {
  const negative = minor < 0n;
  const digits = (negative ? -minor : minor).toString().padStart(decimals + 1, '0');
  const integer = digits.slice(0, digits.length - decimals);
  const text = decimals > 0 ? `${integer}.${digits.slice(-decimals)}` : integer;
  return negative ? `-${text}` : text;
}

/** The sum of amounts in one currency, in exact integer arithmetic; an empty list sums to zero. */
export function sumMoney(amounts: Money[], currency: string): Money {
  const total = amounts
    .filter((money) => money.currency === currency)
    .reduce((sum, money) => sum + toMinor(money.amount), 0n);
  return { amount: fromMinor(total), currency };
}

/** Minor units of a decimal string with the given number of decimals ("-12.30" → -1230n). */
export function toMinor(amount: string, decimals = 2): bigint {
  const negative = amount.startsWith('-');
  const [integerPart = '0', fraction = ''] = amount.replace('-', '').split('.');
  const minor = BigInt(integerPart) * 10n ** BigInt(decimals) + BigInt(fraction.padEnd(decimals, '0') || '0');
  return negative ? -minor : minor;
}
