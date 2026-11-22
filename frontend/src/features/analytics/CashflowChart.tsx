import { useEffect, useRef, useState } from 'react';
import type { CashflowReport } from '../../shared/api/types';
import { toMinor } from '../../shared/money/money';
import { Amount } from '../../shared/ui';
import { axisLabel, monthLabel, monthShortLabel } from './format';

// Two series with one axis, in euros: money in and money out per month, side by side. The colours are
// the validated pair of the design tokens (CVD ΔE 17, contrast ≥ 3:1 on the surface); a legend names
// them, and the values are in the tooltip and in the table below, so nothing is told by colour alone.
const IN = 'var(--color-chart-in)';
const OUT = 'var(--color-chart-out)';

const HEIGHT = 220;
const PAD = { top: 12, right: 8, bottom: 28, left: 64 };

/** Up to five round ticks from zero to at least the maximum: 1, 2 or 5 times a power of ten. */
export function ticksFor(maxCents: number): number[] {
  if (maxCents <= 0) return [0];
  const rough = maxCents / 4;
  const power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 5, 10].map((factor) => factor * power).find((candidate) => candidate >= rough) ?? 10 * power;
  const ticks: number[] = [];
  for (let value = 0; value < maxCents + step; value += step) ticks.push(value);
  return ticks;
}

function useWidth<T extends HTMLElement>() {
  const ref = useRef<T>(null);
  const [width, setWidth] = useState(0);
  useEffect(() => {
    const element = ref.current;
    if (!element) return;
    const observer = new ResizeObserver(([entry]) => setWidth(entry?.contentRect.width ?? 0));
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  return [ref, width] as const;
}

/** `selected`: the month chosen on the page, marked in the chart when it falls within the months shown. */
export function CashflowChart({ report, selected }: { report: CashflowReport; selected?: string }) {
  const [container, width] = useWidth<HTMLDivElement>();
  const [active, setActive] = useState<number | null>(null);
  const months = report.months.map((month) => ({
    ...month,
    inCents: Number(toMinor(month.inflow.amount)),
    outCents: Number(toMinor(month.outflow.amount)),
  }));
  const ticks = ticksFor(Math.max(0, ...months.flatMap((month) => [month.inCents, month.outCents])));
  const top = ticks.at(-1) || 1;

  const plotWidth = Math.max(0, width - PAD.left - PAD.right);
  const plotHeight = HEIGHT - PAD.top - PAD.bottom;
  const slot = months.length > 0 ? plotWidth / months.length : 0;
  const bar = Math.max(4, Math.min(28, (slot - 12) / 2 - 1));
  const y = (cents: number) => PAD.top + plotHeight - (cents / top) * plotHeight;
  const shown = active === null ? null : months[active];

  return (
    <div>
      <div className="mb-3 flex flex-wrap items-center gap-x-5 gap-y-1 text-sm text-ink-700" aria-hidden>
        <span className="flex items-center gap-2">
          <span className="size-3 rounded-sm" style={{ background: IN }} /> Entrate
        </span>
        <span className="flex items-center gap-2">
          <span className="size-3 rounded-sm" style={{ background: OUT }} /> Uscite
        </span>
      </div>

      <div ref={container} className="relative">
        {width > 0 && (
          <svg width={width} height={HEIGHT} role="img" aria-label={`Entrate e uscite degli ultimi ${months.length} mesi: i valori sono nella tabella`}>
            {ticks.map((tick) => (
              <g key={tick}>
                <line x1={PAD.left} x2={width - PAD.right} y1={y(tick)} y2={y(tick)} stroke="var(--color-line)" strokeWidth={1} />
                <text x={PAD.left - 8} y={y(tick)} dy="0.32em" textAnchor="end" className="fill-ink-500 text-[11px] tabular-nums">
                  {axisLabel(tick)}
                </text>
              </g>
            ))}
            {months.map((month, index) => {
              const center = PAD.left + slot * index + slot / 2;
              const highlighted = active === null || active === index;
              const isSelected = month.month === selected;
              return (
                <g
                  key={month.month}
                  tabIndex={0}
                  role="button"
                  aria-current={isSelected ? 'date' : undefined}
                  aria-label={`${monthLabel(month.month)}: entrate ${month.inflow.amount} euro, uscite ${month.outflow.amount} euro`}
                  onMouseEnter={() => setActive(index)}
                  onMouseLeave={() => setActive(null)}
                  onFocus={() => setActive(index)}
                  onBlur={() => setActive(null)}
                  className="outline-none focus-visible:[&>rect:first-child]:stroke-accent-600"
                >
                  {/* The hit target is the whole column, wider than the bars. */}
                  <rect
                    x={center - slot / 2}
                    y={PAD.top}
                    width={slot}
                    height={plotHeight}
                    fill={active === index ? 'var(--color-mist)' : isSelected ? 'var(--color-accent-50)' : 'transparent'}
                    strokeWidth={2}
                    rx={6}
                  />
                  <rect x={center - bar - 1} y={y(month.inCents)} width={bar} height={Math.max(0, y(0) - y(month.inCents))} rx={3} fill={IN} opacity={highlighted ? 1 : 0.35} />
                  <rect x={center + 1} y={y(month.outCents)} width={bar} height={Math.max(0, y(0) - y(month.outCents))} rx={3} fill={OUT} opacity={highlighted ? 1 : 0.35} />
                  <text x={center} y={HEIGHT - 8} textAnchor="middle" className={isSelected ? 'fill-ink-900 text-[11px] font-bold' : 'fill-ink-500 text-[11px]'}>
                    {monthShortLabel(month.month)}
                  </text>
                </g>
              );
            })}
            <line x1={PAD.left} x2={width - PAD.right} y1={y(0)} y2={y(0)} stroke="var(--color-line-strong)" strokeWidth={1} />
          </svg>
        )}
        {shown && active !== null && (
          <div
            role="status"
            className="pointer-events-none absolute top-0 z-10 w-48 rounded-control border border-line bg-surface p-3 text-xs shadow-pop"
            style={{ left: Math.min(Math.max(0, PAD.left + slot * active + slot / 2 - 96), Math.max(0, width - 192)) }}
          >
            <p className="mb-1.5 font-semibold text-ink-900 first-letter:uppercase">{monthLabel(shown.month)}</p>
            <p className="flex justify-between gap-3 text-ink-700">
              Entrate <Amount money={shown.inflow} className="font-semibold text-ink-900" />
            </p>
            <p className="flex justify-between gap-3 text-ink-700">
              Uscite <Amount money={shown.outflow} className="font-semibold text-ink-900" />
            </p>
            <p className="mt-1 flex justify-between gap-3 border-t border-line pt-1 text-ink-700">
              Netto <Amount money={shown.net} className="font-semibold text-ink-900" />
            </p>
          </div>
        )}
      </div>

      <details className="mt-3 text-sm">
        <summary className="cursor-pointer font-semibold text-accent-600">Vedi i dati in tabella</summary>
        <div className="mt-3 overflow-x-auto">
          <table className="w-full text-sm">
            <caption className="sr-only">Entrate, uscite e netto per mese</caption>
            <thead>
              <tr className="border-b border-line text-left text-xs text-ink-500 uppercase">
                <th scope="col" className="py-2 font-semibold">Mese</th>
                <th scope="col" className="py-2 text-right font-semibold">Entrate</th>
                <th scope="col" className="py-2 text-right font-semibold">Uscite</th>
                <th scope="col" className="py-2 text-right font-semibold">Netto</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {months.map((month) => (
                <tr key={month.month}>
                  <th scope="row" className="py-2 text-left font-medium text-ink-900 first-letter:uppercase">{monthLabel(month.month)}</th>
                  <td className="py-2 text-right"><Amount money={month.inflow} /></td>
                  <td className="py-2 text-right"><Amount money={month.outflow} /></td>
                  <td className="py-2 text-right font-semibold"><Amount money={month.net} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  );
}
