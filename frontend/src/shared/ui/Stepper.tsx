import { Check } from 'lucide-react';
import { cn } from './cn';

/**
 * The steps of a flow that really is a sequence. The current step is announced with aria-current;
 * completed steps show a check instead of their number.
 */
export function Stepper({ steps, current }: { steps: string[]; current: number }) {
  return (
    <ol className="flex items-center gap-2" aria-label="Passaggi">
      {steps.map((label, index) => {
        const done = index < current;
        const active = index === current;
        return (
          // On a phone only the current step has its label: it takes the width of its text (max-sm:flex-auto)
          // instead of an equal share, which cut "Verifica" to "Verifi…".
          <li
            key={label}
            className={cn('flex min-w-0 flex-1 items-center gap-2 last:flex-none', active && 'max-sm:flex-auto')}
            aria-current={active ? 'step' : undefined}
          >
            <span
              className={cn(
                'flex size-7 shrink-0 items-center justify-center rounded-full text-xs font-bold tabular-nums transition-colors',
                done && 'bg-accent-600 text-white',
                active && 'bg-navy-900 text-white',
                !done && !active && 'bg-mist text-ink-500',
              )}
            >
              {done ? <Check className="size-3.5" aria-hidden /> : index + 1}
            </span>
            <span className={cn('truncate text-sm', active ? 'font-semibold text-ink-900' : 'text-ink-500', !active && 'hidden sm:inline')}>
              {label}
              {done && <span className="sr-only"> (completato)</span>}
            </span>
            {index < steps.length - 1 && <span aria-hidden className={cn('h-px min-w-3 flex-1', done ? 'bg-accent-600' : 'bg-line-strong')} />}
          </li>
        );
      })}
    </ol>
  );
}
