import { describe, expect, it } from 'vitest';
import { romeMonthKey } from './rome';

describe('romeMonthKey', () => {
  it('uses the Italian calendar, not UTC', () => {
    // 23:30 UTC on 31 October is 00:30 on 1 November in Italy (UTC+1 in winter).
    expect(romeMonthKey(new Date('2026-10-31T23:30:00Z'))).toBe('2026-11');
    expect(romeMonthKey(new Date('2026-10-31T22:30:00Z'))).toBe('2026-10');
    // In summer Italy is UTC+2: 22:30 UTC on 30 June is already July.
    expect(romeMonthKey(new Date('2026-06-30T22:30:00Z'))).toBe('2026-07');
  });
});
