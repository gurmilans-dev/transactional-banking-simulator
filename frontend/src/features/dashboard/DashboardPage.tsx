import { ArrowDownLeft, ArrowRight, ArrowUpRight, ChartPie, ReceiptText, RefreshCw, Send, Wallet } from 'lucide-react';
import { Link } from 'react-router';
import type { Account } from '../../shared/api/types';
import { sumMoney } from '../../shared/money/money';
import { formatDateTime, formatLongDate, formatMonthName, formatTime, greeting } from '../../shared/time/rome';
import { AccountNumber, Alert, Amount, Badge, ButtonLink, Card, EmptyState, SectionHeading, Skeleton, cn } from '../../shared/ui';
import { STATUS, productIcon } from '../accounts/accountText';
import { useAccounts, useRecentMovements, type AccountMovement } from '../accounts/queries';
import { useAuth } from '../auth/AuthContext';
import { AnalyticsError } from '../analytics/AnalyticsError';
import { CategoryBars } from '../analytics/CategoryBars';
import { currentMonth, useCashflow, useSpending } from '../analytics/queries';
import { movementCounterparty, movementIcon, movementTitle } from '../movements/movementText';

const CURRENCY = 'EUR';
// The same request as the analysis page (six months): one cached report serves both pages.
const CASHFLOW_MONTHS = 6;

/** The first page after signing in: what the person has, what just happened, and the one frequent action. */
export function DashboardPage() {
  const { user } = useAuth();
  const accounts = useAccounts();
  const now = new Date();
  const firstName = user?.fullName.trim().split(/\s+/)[0] ?? '';

  return (
    <>
      <div>
        <p className="font-display text-2xl font-bold tracking-tight text-ink-900 sm:text-3xl">
          {greeting(now)}, {firstName}
        </p>
        <p className="mt-1 text-sm text-ink-500 first-letter:uppercase">{formatLongDate(now)}</p>
      </div>

      {accounts.isError && (
        <Alert tone="error" title="Non riusciamo a caricare i tuoi conti">
          {accounts.error.message} Riprova tra poco.
        </Alert>
      )}

      {/* grid-cols-1, not the implicit column: a column sized "auto" grows to the widest unbroken line of
          its content (the truncated movement rows), and on a phone the page became wider than the screen. */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        <BalancePanel className="lg:col-span-2" />
        <MonthFlowsCard />
      </div>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-5">
        <section className="space-y-3 lg:col-span-2" aria-label="I tuoi conti">
          <SectionHeading
            title="I tuoi conti"
            action={
              <Link to="/conti" className="text-sm font-semibold text-accent-600 hover:underline">
                Gestisci
              </Link>
            }
          />
          <AccountList accounts={accounts.data} loading={accounts.isPending} />
          <SpendingSummary />
        </section>
        <section className="space-y-3 lg:col-span-3" aria-label="Ultimi movimenti">
          <SectionHeading
            title="Ultimi movimenti"
            action={
              <Link to="/movimenti" className="inline-flex items-center gap-1 text-sm font-semibold text-accent-600 hover:underline">
                Estratto conto <ArrowRight className="size-4" aria-hidden />
              </Link>
            }
          />
          <RecentMovements accounts={accounts.data} />
        </section>
      </div>

    </>
  );
}

/**
 * The one deep green surface of the application: the money the person can use now, and the action
 * they came for. A flat colour with a single champagne rule: no gradient, no glow.
 */
function BalancePanel({ className }: { className?: string }) {
  const accounts = useAccounts();
  const active = accounts.data?.filter((account) => account.status !== 'CLOSED' && account.currency === CURRENCY) ?? [];
  const total = sumMoney(active.map((account) => account.balance), CURRENCY);

  return (
    <section
      aria-label="Saldo disponibile"
      className={cn('relative overflow-hidden rounded-panel bg-forest-900 p-6 text-white shadow-card sm:p-8', className)}
    >
      <div className="relative">
        <div className="flex items-center justify-between gap-4">
          <p className="flex items-center gap-2.5 text-sm font-medium whitespace-nowrap text-white/75">
            <span aria-hidden className="hidden h-px w-6 bg-champagne-500 sm:block" />
            Saldo disponibile
          </p>
          <button
            type="button"
            onClick={() => void accounts.refetch()}
            disabled={accounts.isFetching}
            className="inline-flex h-8 items-center gap-1.5 rounded-full px-2.5 text-xs font-medium whitespace-nowrap text-white/75 transition-colors hover:bg-white/10 hover:text-white focus-visible:outline-champagne-500"
          >
            <RefreshCw className={cn('size-3.5', accounts.isFetching && 'animate-spin')} aria-hidden />
            {accounts.isFetching ? 'Aggiornamento…' : accounts.dataUpdatedAt ? `Aggiornato alle ${formatTime(new Date(accounts.dataUpdatedAt))}` : 'Aggiorna'}
          </button>
        </div>
        {accounts.isPending ? (
          <Skeleton className="mt-3 h-12 w-56 bg-white/15" />
        ) : (
          <p className="mt-2 font-display text-4xl font-bold tracking-tight sm:text-5xl" data-testid="total-balance">
            <Amount money={total} display />
          </p>
        )}
        <p className="mt-2 text-sm text-white/65">
          {accounts.isPending
            ? ' '
            : active.length === 0
              ? 'Non hai ancora un conto aperto.'
              : active.length === 1
                ? 'Su 1 conto in euro.'
                : `Somma di ${active.length} conti in euro.`}
        </p>
        <div className="mt-6 flex flex-wrap gap-3">
          <ButtonLink
            to="/bonifici"
            variant="onDark"
            size="lg"
            icon={Send}
            aria-disabled={active.length === 0 || undefined}
            className={cn(active.length === 0 && 'pointer-events-none opacity-50')}
          >
            Nuovo bonifico
          </ButtonLink>
          <ButtonLink to="/movimenti" variant="onDarkGhost" size="lg" icon={ReceiptText}>
            Estratto conto
          </ButtonLink>
        </div>
      </div>
    </section>
  );
}

/**
 * Money in and out this month, from the same report as the analysis page: one source, so the two pages
 * can never disagree. Transfers between the person's own accounts are left out.
 */
function MonthFlowsCard() {
  const cashflow = useCashflow(CASHFLOW_MONTHS);
  const month = cashflow.data?.months.find((row) => row.month === currentMonth());
  const rows = [
    { label: 'Entrate', icon: ArrowDownLeft, money: month?.inflow, direction: 'CREDIT' as const, tint: 'bg-credit-50 text-credit-700' },
    { label: 'Uscite', icon: ArrowUpRight, money: month?.outflow, direction: 'DEBIT' as const, tint: 'bg-mist text-ink-700' },
  ];
  return (
    <Card className="flex flex-col p-6">
      <h2 className="text-base font-semibold text-ink-900">Entrate e uscite</h2>
      <p className="text-sm text-ink-500 first-letter:uppercase">{formatMonthName(new Date())}</p>
      {cashflow.isError ? (
        <div className="mt-4">
          <AnalyticsError error={cashflow.error} onRetry={() => void cashflow.refetch()} retrying={cashflow.isFetching} />
        </div>
      ) : (
        <dl className="mt-5 flex-1 space-y-4">
          {rows.map(({ label, icon: Icon, money, direction, tint }) => (
            <div key={label} className="flex items-center gap-3">
              <span className={cn('flex size-10 shrink-0 items-center justify-center rounded-full', tint)}>
                <Icon className="size-5" aria-hidden />
              </span>
              <dt className="flex-1 text-sm font-medium text-ink-700">{label}</dt>
              <dd className="text-lg font-semibold text-ink-900" data-testid={`month-${direction === 'CREDIT' ? 'inflow' : 'outflow'}`}>
                {cashflow.isPending ? (
                  <Skeleton className="h-6 w-24" />
                ) : (
                  <Amount
                    money={money ?? { amount: '0.00', currency: CURRENCY }}
                    direction={!money || Number(money.amount) === 0 ? undefined : direction}
                  />
                )}
              </dd>
            </div>
          ))}
        </dl>
      )}
      <p className="mt-5 border-t border-line pt-3 text-xs leading-relaxed text-ink-500">
        Esclusi i giroconti tra i tuoi conti. Un bonifico appena fatto compare entro pochi secondi.
      </p>
    </Card>
  );
}

function AccountList({ accounts, loading }: { accounts: Account[] | undefined; loading: boolean }) {
  if (loading) {
    return (
      <Card className="divide-y divide-line">
        {[0, 1].map((row) => (
          <div key={row} className="flex items-center gap-3 p-4">
            <Skeleton className="size-10 rounded-full" />
            <div className="flex-1 space-y-2">
              <Skeleton className="h-4 w-28" />
              <Skeleton className="h-3 w-40" />
            </div>
            <Skeleton className="h-5 w-20" />
          </div>
        ))}
      </Card>
    );
  }
  if (!accounts) return null;
  if (accounts.length === 0) {
    return (
      <Card>
        <EmptyState icon={Wallet} title="Nessun conto" action={<ButtonLink to="/conti">Apri il primo conto</ButtonLink>}>
          Apri un conto per ricevere e inviare bonifici.
        </EmptyState>
      </Card>
    );
  }
  return (
    <Card className="divide-y divide-line">
      {accounts.map((account) => {
        const Icon = productIcon(account);
        return (
          <div key={account.id} className="flex items-center gap-3 p-4">
            <span className="flex size-10 shrink-0 items-center justify-center rounded-full bg-accent-50 text-accent-600">
              <Icon className="size-5" aria-hidden />
            </span>
            <div className="min-w-0 flex-1">
              <Link to={`/movimenti?conto=${account.id}`} className="block truncate text-sm font-semibold text-ink-900 hover:text-accent-700">
                {account.displayName}
              </Link>
              <AccountNumber value={account.accountNumber} />
            </div>
            <div className="text-right">
              <p className="text-sm font-semibold text-ink-900">
                <Amount money={account.balance} />
              </p>
              {account.status !== 'ACTIVE' && <Badge tone={STATUS[account.status].tone}>{STATUS[account.status].label}</Badge>}
            </div>
          </div>
        );
      })}
    </Card>
  );
}

function RecentMovements({ accounts }: { accounts: Account[] | undefined }) {
  const recent = useRecentMovements(accounts, 6);
  const several = (accounts?.length ?? 0) > 1;

  if (recent.isError) {
    return <Alert tone="error">{recent.error.message}</Alert>;
  }
  if (recent.isPending) {
    return (
      <Card className="divide-y divide-line">
        {[0, 1, 2, 3].map((row) => (
          <div key={row} className="flex items-center gap-3 p-4">
            <Skeleton className="size-10 rounded-full" />
            <div className="flex-1 space-y-2">
              <Skeleton className="h-4 w-40" />
              <Skeleton className="h-3 w-56" />
            </div>
            <Skeleton className="h-5 w-16" />
          </div>
        ))}
      </Card>
    );
  }
  if (recent.data.length === 0) {
    return (
      <Card>
        <EmptyState icon={ReceiptText} title="Ancora nessun movimento">
          Quando invii o ricevi un bonifico lo trovi qui, con il saldo aggiornato.
        </EmptyState>
      </Card>
    );
  }
  return (
    <Card>
      <ul className="divide-y divide-line">
        {recent.data.map((movement) => (
          <RecentRow key={`${movement.account.id}-${movement.sequence}`} movement={movement} showAccount={several} />
        ))}
      </ul>
    </Card>
  );
}

function RecentRow({ movement, showAccount }: { movement: AccountMovement; showAccount: boolean }) {
  const Icon = movementIcon(movement);
  const counterparty = movementCounterparty(movement);
  return (
    <li className="flex items-center gap-3 p-4">
      <span
        className={cn(
          'flex size-10 shrink-0 items-center justify-center rounded-full',
          movement.direction === 'CREDIT' ? 'bg-credit-50 text-credit-700' : 'bg-mist text-ink-700',
        )}
      >
        <Icon className="size-5" aria-hidden />
      </span>
      <div className="min-w-0 flex-1">
        <p className="truncate text-sm font-semibold text-ink-900">{movementTitle(movement)}</p>
        <p className="truncate text-xs text-ink-500">
          {[counterparty, formatDateTime(movement.postedAt), showAccount ? movement.account.displayName : null].filter(Boolean).join(' · ')}
        </p>
      </div>
      <p className="text-sm font-semibold text-ink-900">
        <Amount money={movement.amount} direction={movement.direction} />
      </p>
    </li>
  );
}

/** The three largest categories of the month, from the analytics: a door to the full analysis. */
function SpendingSummary() {
  const spending = useSpending(currentMonth());
  return (
    <Card className="p-5">
      <div className="flex items-center justify-between gap-3">
        <h3 className="font-sans text-sm font-semibold tracking-normal text-ink-900">Spese del mese per categoria</h3>
        <Link to="/analisi" className="inline-flex items-center gap-1 text-sm font-semibold text-accent-600 hover:underline">
          Analisi <ArrowRight className="size-4" aria-hidden />
        </Link>
      </div>
      <div className="mt-4">
        {spending.isPending && <Skeleton className="h-24 w-full" />}
        {spending.isError && (
          <AnalyticsError error={spending.error} onRetry={() => void spending.refetch()} retrying={spending.isFetching} />
        )}
        {spending.data && spending.data.categories.length === 0 && (
          <p className="flex items-center gap-2 text-sm text-ink-500">
            <ChartPie className="size-4" aria-hidden />
            Nessuna spesa nel mese in corso.
          </p>
        )}
        {spending.data && spending.data.categories.length > 0 && <CategoryBars report={spending.data} limit={3} />}
      </div>
    </Card>
  );
}