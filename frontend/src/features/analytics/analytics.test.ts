import { describe, expect, it } from 'vitest';
import { ticksFor } from './CashflowChart';
import { monthLabel, shareLabel } from './format';
import { shiftMonth } from './queries';

describe('shiftMonth', () => {
  it('moves across the years', () => {
    expect(shiftMonth('2026-01', -1)).toBe('2025-12');
    expect(shiftMonth('2026-12', 1)).toBe('2027-01');
    expect(shiftMonth('2026-11', -6)).toBe('2026-05');
  });
});

describe('ticksFor', () => {
  it('gives round ticks from zero that cover the maximum', () => {
    expect(ticksFor(231_500)).toEqual([0, 100_000, 200_000, 300_000]);
    expect(ticksFor(0)).toEqual([0]);
    const ticks = ticksFor(87_300);
    expect(ticks[0]).toBe(0);
    expect(ticks.at(-1)!).toBeGreaterThanOrEqual(87_300);
    expect(ticks.length).toBeLessThanOrEqual(6);
  });
});

describe('labels', () => {
  it('writes months and shares in Italian', () => {
    expect(monthLabel('2026-11')).toBe('novembre 2026');
    // Italian writes the decimal comma; the space before % depends on the ICU data of the runtime.
    expect(shareLabel('0.5645')).toMatch(/^56,5\s?%$/);
  });
});
