import { Check, Copy } from 'lucide-react';
import { useEffect, useState } from 'react';
import { cn } from './cn';

/**
 * Copies a value to the clipboard. The confirmation replaces the icon for a moment and is announced
 * to screen readers. Without clipboard permission nothing happens: the value stays selectable.
 */
export function CopyButton({ value, label, tone = 'default' }: { value: string; label: string; tone?: 'default' | 'onDark' }) {
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    if (!copied) return;
    const timer = setTimeout(() => setCopied(false), 1800);
    return () => clearTimeout(timer);
  }, [copied]);

  async function copy() {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  }

  return (
    <>
      <button
        type="button"
        onClick={() => void copy()}
        aria-label={label}
        title={label}
        className={cn(
          'inline-flex size-7 shrink-0 items-center justify-center rounded-md transition-colors',
          tone === 'onDark' ? 'hover:bg-white/10 hover:text-white' : 'hover:bg-mist hover:text-ink-900',
        )}
      >
        {copied ? <Check className="size-3.5 text-credit-600" aria-hidden /> : <Copy className="size-3.5" aria-hidden />}
      </button>
      <span role="status" className="sr-only">
        {copied ? 'Copiato' : ''}
      </span>
    </>
  );
}
