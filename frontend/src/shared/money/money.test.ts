import { describe, expect, it } from 'vitest';
import { isValidAccountNumber } from './accountNumber';
import { formatMoney, fromMinor, parseAmount, sumMoney, toMinor } from './money';

describe('parseAmount', () => {
  it('reads dots and commas into exact minor units', () => {
    expect(parseAmount('125.50')).toEqual({ ok: true, minor: 12550n, amount: '125.50' });
    expect(parseAmount('125,5')).toEqual({ ok: true, minor: 12550n, amount: '125.50' });
    expect(parseAmount('007')).toEqual({ ok: true, minor: 700n, amount: '7.00' });
  });

  it('never rounds: too many decimals is an error', () => {
    expect(parseAmount('10.005')).toEqual({ ok: false, reason: 'scale' });
  });

  it('rejects anything that is not a plain positive amount', () => {
    for (const input of ['', '-5', '1e3', '12.3.4', 'abc', '1 000']) {
      expect(parseAmount(input)).toMatchObject({ ok: false, reason: 'format' });
    }
    expect(parseAmount('0.00')).toEqual({ ok: false, reason: 'zero' });
  });

  it('keeps very large amounts exact, beyond what a double can represent', () => {
    const parsed = parseAmount('999999999999999.99');
    expect(parsed).toEqual({ ok: true, minor: 99999999999999999n, amount: '999999999999999.99' });
    expect(99999999999999999n > BigInt(Number.MAX_SAFE_INTEGER)).toBe(true);
  });
});

describe('formatMoney and toMinor', () => {
  it('formats the decimal string as an Italian bank does, always grouping the thousands, without floating point', () => {
    expect(formatMoney({ amount: '1234.50', currency: 'EUR' })).toBe('1.234,50 €');
    expect(formatMoney({ amount: '9007199254740993.01', currency: 'EUR' })).toContain('9.007.199.254.740.993,01');
  });

  it('leaves amounts below a thousand ungrouped', () => {
    expect(formatMoney({ amount: '999.00', currency: 'EUR' })).toBe('999,00 €');
  });

  it('converts signed decimal strings to minor units', () => {
    expect(toMinor('-12.30')).toBe(-1230n);
    expect(toMinor('0.05')).toBe(5n);
  });

  it('converts minor units back to the decimal string, as the inverse of toMinor', () => {
    for (const amount of ['0.00', '0.05', '-0.05', '12.30', '-12.30', '999999999999999.99']) {
      expect(fromMinor(toMinor(amount))).toBe(amount);
    }
  });

  it('sums amounts of one currency exactly, where floating point would not', () => {
    const sum = sumMoney(
      [
        { amount: '0.10', currency: 'EUR' },
        { amount: '0.20', currency: 'EUR' },
        { amount: '5.00', currency: 'USD' },
      ],
      'EUR',
    );
    expect(sum).toEqual({ amount: '0.30', currency: 'EUR' });
    expect(0.1 + 0.2).not.toBe(0.3);
    expect(sumMoney([], 'EUR')).toEqual({ amount: '0.00', currency: 'EUR' });
  });
});

describe('isValidAccountNumber', () => {
  it('accepts valid check digits, ignoring spaces and case', () => {
    expect(isValidAccountNumber('FB97000000000001')).toBe(true);
    expect(isValidAccountNumber('fb97 0000 0000 0001')).toBe(true);
  });

  it('catches a typing error before any request', () => {
    expect(isValidAccountNumber('FB97000000000002')).toBe(false);
    expect(isValidAccountNumber('FB79000000000001')).toBe(false);
    expect(isValidAccountNumber('IT97000000000001')).toBe(false);
  });
});
