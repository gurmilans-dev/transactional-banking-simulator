import { moneyFormatter, type Money } from '../money/money';
import { cn } from './cn';

/**
 * An amount, typeset: tabular figures, never wrapped. The text is exactly what formatMoney returns
 * (Intl formats the decimal string, no floating point), optionally with a leading sign.
 *
 * `direction` is how the money moved for the person reading: a credit is green with "+", a debit
 * stays ink with "−" (red is for errors). `display` sets the cents and the symbol smaller, for the
 * few large figures of a page.
 */
export function Amount({
  money,
  direction,
  display = false,
  className,
}: {
  money: Money;
  direction?: 'CREDIT' | 'DEBIT';
  display?: boolean;
  className?: string;
}) {
  const parts = moneyFormatter(money.currency).formatToParts(money.amount as `${number}`);
  const firstMinor = parts.findIndex((part) => part.type === 'decimal');
  const major = firstMinor === -1 ? parts : parts.slice(0, firstMinor);
  const minor = firstMinor === -1 ? [] : parts.slice(firstMinor);
  const text = (list: Intl.NumberFormatPart[]) => list.map((part) => part.value).join('');
  return (
    <span className={cn('tabular-nums whitespace-nowrap', direction === 'CREDIT' && 'text-credit-700', className)}>
      {/* The sign keeps its natural width: as a tabular figure it would stand apart from the number. */}
      {direction && <span className="normal-nums">{direction === 'CREDIT' ? '+' : '−'}</span>}
      {text(major)}
      {display ? <span className="text-[0.62em] font-medium opacity-80">{text(minor)}</span> : text(minor)}
    </span>
  );
}
