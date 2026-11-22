import { CircleCheck, CircleExclamationPoint, Info, LoaderCircle, TriangleExclamationPoint, type LucideIcon } from 'lucide-react';
import {
  createContext,
  useContext,
  useId,
  type ButtonHTMLAttributes,
  type InputHTMLAttributes,
  type ReactNode,
  type SelectHTMLAttributes,
} from 'react';
import { Link, type LinkProps } from 'react-router';
import { cn } from './cn';

// The building blocks of every screen, styled once from the design tokens in index.css.

export function Card({ children, className }: { children: ReactNode; className?: string }) {
  return <div className={cn('rounded-card border border-line bg-surface shadow-card', className)}>{children}</div>;
}

type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger' | 'onDark' | 'onDarkGhost';
type ButtonSize = 'sm' | 'md' | 'lg';

const BUTTON_VARIANTS: Record<ButtonVariant, string> = {
  primary: 'bg-accent-600 text-white hover:bg-accent-700 active:bg-accent-700 disabled:bg-ink-300',
  secondary: 'border border-line-strong bg-surface text-ink-900 hover:bg-mist disabled:text-ink-400',
  ghost: 'text-accent-600 hover:bg-accent-50 disabled:text-ink-400',
  danger: 'border border-danger-200 bg-surface text-danger-700 hover:bg-danger-50 disabled:text-ink-400',
  // On the deep green and navy surfaces the focus ring is champagne: forest green would not show.
  onDark: 'bg-white text-ink-900 hover:bg-accent-50 focus-visible:outline-champagne-500',
  onDarkGhost: 'text-white ring-1 ring-inset ring-white/30 hover:bg-white/10 focus-visible:outline-champagne-500',
};

// lg is the touch size (48 px): the primary action of a form on a phone.
const BUTTON_SIZES: Record<ButtonSize, string> = {
  sm: 'h-9 gap-1.5 px-3 text-sm',
  md: 'h-10 gap-2 px-4 text-sm',
  lg: 'h-12 gap-2 px-5 text-base',
};

export function buttonClasses(variant: ButtonVariant = 'primary', size: ButtonSize = 'md', className?: string): string {
  return cn(
    'inline-flex shrink-0 items-center justify-center rounded-control font-semibold whitespace-nowrap',
    'transition-colors duration-150 disabled:cursor-not-allowed',
    BUTTON_VARIANTS[variant],
    BUTTON_SIZES[size],
    className,
  );
}

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  /** Shows a spinner and blocks the button: the action is running and must not start twice. */
  loading?: boolean;
  icon?: LucideIcon;
}

export function Button({ variant, size, loading = false, icon: Icon, className, children, disabled, type = 'button', ...props }: ButtonProps) {
  return (
    <button
      type={type}
      className={buttonClasses(variant, size, className)}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      {...props}
    >
      {loading ? <LoaderCircle className="size-4 animate-spin" aria-hidden /> : Icon ? <Icon className="size-4" aria-hidden /> : null}
      {children}
    </button>
  );
}

/** A navigation link that looks like a button. */
export function ButtonLink({
  variant,
  size,
  icon: Icon,
  className,
  children,
  ...props
}: LinkProps & { variant?: ButtonVariant; size?: ButtonSize; icon?: LucideIcon }) {
  return (
    <Link className={buttonClasses(variant, size, className)} {...props}>
      {Icon ? <Icon className="size-4" aria-hidden /> : null}
      {children}
    </Link>
  );
}

export function IconButton({
  label,
  icon: Icon,
  className,
  ...props
}: Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'children'> & { label: string; icon: LucideIcon }) {
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      className={cn(
        'inline-flex size-9 shrink-0 items-center justify-center rounded-control text-ink-500 transition-colors',
        'hover:bg-mist hover:text-ink-900 disabled:cursor-not-allowed disabled:text-ink-300',
        className,
      )}
      {...props}
    >
      <Icon className="size-4" aria-hidden />
    </button>
  );
}

// --- Form fields -------------------------------------------------------------------------------

interface FieldWiring {
  id: string;
  describedBy: string | undefined;
  invalid: boolean;
}

const FieldContext = createContext<FieldWiring | null>(null);

/**
 * A labelled control with its hint and error. The control inside (Input, Select) picks up the id and
 * the aria attributes from here, so a screen reader announces the error together with the field.
 */
export function Field({
  label,
  hint,
  error,
  optional = false,
  children,
}: {
  label: string;
  hint?: string;
  error?: string | null;
  optional?: boolean;
  children: ReactNode;
}) {
  const id = useId();
  const hintId = `${id}-hint`;
  const errorId = `${id}-error`;
  const describedBy = [hint ? hintId : null, error ? errorId : null].filter(Boolean).join(' ') || undefined;
  return (
    <div className="space-y-1.5">
      <label htmlFor={id} className="flex items-baseline justify-between text-sm font-semibold text-ink-900">
        {label}
        {optional && <span className="text-xs font-normal text-ink-500">facoltativo</span>}
      </label>
      <FieldContext.Provider value={{ id, describedBy, invalid: Boolean(error) }}>{children}</FieldContext.Provider>
      {hint && !error && (
        <p id={hintId} className="text-xs text-ink-500">
          {hint}
        </p>
      )}
      {error && (
        <p id={errorId} className="flex items-start gap-1.5 text-sm text-danger-700">
          <CircleExclamationPoint className="mt-0.5 size-4 shrink-0" aria-hidden />
          {error}
        </p>
      )}
    </div>
  );
}

const CONTROL =
  'h-11 w-full rounded-control border bg-surface px-3 text-base text-ink-900 placeholder:text-ink-400 ' +
  'transition-colors focus:border-accent-600 focus:outline-2 focus:outline-offset-0 focus:outline-accent-200 ' +
  'disabled:bg-mist disabled:text-ink-500 sm:text-sm';

function controlClasses(invalid: boolean, className?: string) {
  return cn(CONTROL, invalid ? 'border-danger-700' : 'border-line-control hover:border-ink-500', className);
}

export function Input({ className, trailing, ...props }: InputHTMLAttributes<HTMLInputElement> & { trailing?: ReactNode }) {
  const field = useContext(FieldContext);
  const input = (
    <input
      id={field?.id}
      aria-describedby={field?.describedBy}
      aria-invalid={field?.invalid || undefined}
      className={controlClasses(field?.invalid ?? false, cn(trailing ? 'pr-11' : null, className))}
      {...props}
    />
  );
  if (!trailing) return input;
  return (
    <div className="relative">
      {input}
      <div className="absolute inset-y-0 right-1 flex items-center text-ink-500">{trailing}</div>
    </div>
  );
}

export function Select({ className, ...props }: SelectHTMLAttributes<HTMLSelectElement>) {
  const field = useContext(FieldContext);
  return (
    <select
      id={field?.id}
      aria-describedby={field?.describedBy}
      aria-invalid={field?.invalid || undefined}
      className={controlClasses(field?.invalid ?? false, className)}
      {...props}
    />
  );
}

// --- Feedback ----------------------------------------------------------------------------------

export type Tone = 'error' | 'warning' | 'success' | 'info';

const TONES: Record<Tone, { box: string; icon: LucideIcon }> = {
  error: { box: 'border-danger-200 bg-danger-50 text-danger-700', icon: CircleExclamationPoint },
  warning: { box: 'border-warning-200 bg-warning-50 text-warning-800', icon: TriangleExclamationPoint },
  success: { box: 'border-credit-600/30 bg-credit-50 text-credit-700', icon: CircleCheck },
  info: { box: 'border-info-200 bg-info-50 text-info-700', icon: Info },
};

export function Alert({ tone, title, children, action }: { tone: Tone; title?: string; children?: ReactNode; action?: ReactNode }) {
  const { box, icon: Icon } = TONES[tone];
  return (
    <div role={tone === 'error' ? 'alert' : 'status'} className={cn('flex items-start gap-3 rounded-control border px-4 py-3 text-sm', box)}>
      <Icon className="mt-0.5 size-4 shrink-0" aria-hidden />
      <div className="min-w-0 flex-1 space-y-0.5">
        {title && <p className="font-semibold">{title}</p>}
        {children && <div className="text-ink-900/90">{children}</div>}
      </div>
      {action}
    </div>
  );
}

type BadgeTone = 'neutral' | 'success' | 'warning' | 'danger' | 'accent';

const BADGES: Record<BadgeTone, string> = {
  neutral: 'bg-mist text-ink-700',
  success: 'bg-credit-50 text-credit-700',
  warning: 'bg-warning-50 text-warning-800',
  danger: 'bg-danger-50 text-danger-700',
  accent: 'bg-accent-50 text-accent-700',
};

export function Badge({ tone = 'neutral', children }: { tone?: BadgeTone; children: ReactNode }) {
  return (
    <span className={cn('inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-semibold whitespace-nowrap', BADGES[tone])}>
      {children}
    </span>
  );
}

/** A placeholder with the shape of the content that is loading. */
export function Skeleton({ className }: { className?: string }) {
  return <div aria-hidden className={cn('animate-shimmer rounded-md bg-mist', className)} />;
}

export function Spinner({ label = 'Caricamento…' }: { label?: string }) {
  return (
    <div className="flex items-center gap-2 text-sm text-ink-500" role="status">
      <LoaderCircle className="size-4 animate-spin text-accent-600" aria-hidden />
      {label}
    </div>
  );
}

/** Nothing to show: says why, and what the person can do next. */
export function EmptyState({
  icon: Icon,
  title,
  children,
  action,
}: {
  icon: LucideIcon;
  title: string;
  children?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="flex flex-col items-center px-6 py-10 text-center">
      <div className="mb-4 flex size-12 items-center justify-center rounded-full bg-accent-50 text-accent-600">
        <Icon className="size-5" aria-hidden />
      </div>
      <h3 className="text-base font-semibold text-ink-900">{title}</h3>
      {children && <p className="mt-1 max-w-sm text-sm text-ink-500">{children}</p>}
      {action && <div className="mt-5">{action}</div>}
    </div>
  );
}

/** The heading of a block inside a page, with an optional action on the right. */
export function SectionHeading({ title, action }: { title: string; action?: ReactNode }) {
  return (
    <div className="flex items-center justify-between gap-4">
      <h2 className="text-lg font-semibold text-ink-900">{title}</h2>
      {action}
    </div>
  );
}
