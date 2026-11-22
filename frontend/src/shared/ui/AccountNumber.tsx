import { formatAccountNumber, normalizeAccountNumber } from '../money/accountNumber';
import { cn } from './cn';
import { CopyButton } from './CopyButton';

/** An account number in the ledger's mono face, with a button that copies it without spaces. */
export function AccountNumber({ value, className, tone = 'default' }: { value: string; className?: string; tone?: 'default' | 'onDark' }) {
  return (
    <span className={cn('inline-flex items-center gap-1 font-mono text-xs', tone === 'onDark' ? 'text-white/70' : 'text-ink-500', className)}>
      <span className="select-all">{formatAccountNumber(value)}</span>
      <CopyButton value={normalizeAccountNumber(value)} label="Copia il numero di conto" tone={tone} />
    </span>
  );
}
