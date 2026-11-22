import { ChartPie, ChevronLeft, ChevronRight, Info, ReceiptText } from 'lucide-react';
import type { ReactNode } from 'react';
import { useSearchParams } from 'react-router';
import { categoryOf } from '../../shared/categories';
import { Amount, ButtonLink, Card, EmptyState, IconButton, SectionHeading, Skeleton } from '../../shared/ui';
import { AnalyticsError } from './AnalyticsError';
import { CashflowChart } from './CashflowChart';
import { CategoryBars } from './CategoryBars';
import { monthLabel } from './format';
import { currentMonth, emptyMonthKind, paymentCount, shiftMonth, useCashflow, useSpending } from './queries';

const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;
const CASHFLOW_MONTHS = 6;

/**
 * Where the money went, from the user's own movements (FR-AN-01, FR-AN-02 level 1): spending by
 * category for a month, and money in and out over six months. Transfers between one's own accounts
 * are left out of both. The month is in the address, so a reload or a shared link keeps it.
 *
 * Four states, never confused: loading (skeletons), a report (figures), an empty report (a successful
 * answer with nothing in it) and a failure (what happened, and "Riprova" when it can help).
 */
export function AnalyticsPage() {
  const [params, setParams] = useSearchParams();
  const latest = currentMonth();
  const requested = params.get('mese') ?? '';
  const month = MONTH.test(requested) && requested <= latest ? requested : latest;
  const spending = useSpending(month);
  const cashflow = useCashflow(CASHFLOW_MONTHS);

  function go(to: string) {
    setParams(to === latest ? {} : { mese: to }, { replace: true });
  }

  const report = spending.data;
  const top = report?.categories[0];
  const empty = report ? emptyMonthKind(report, cashflow.data) : null;

  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-1 rounded-control border border-line bg-surface p-1" role="group" aria-label="Mese">
          <IconButton label="Mese precedente" icon={ChevronLeft} onClick={() => go(shiftMonth(month, -1))} />
          <p className="min-w-40 text-center text-sm font-semibold text-ink-900 first-letter:uppercase" aria-live="polite" data-testid="analytics-month">
            {monthLabel(month)}
          </p>
          <IconButton label="Mese successivo" icon={ChevronRight} onClick={() => go(shiftMonth(month, 1))} disabled={month >= latest} />
        </div>
        <p className="flex items-center gap-1.5 text-xs text-ink-500">
          <Info className="size-3.5 shrink-0" aria-hidden />
          Calcolate sui tuoi movimenti, esclusi i giroconti; i nuovi movimenti compaiono entro pochi secondi.
        </p>
      </div>

      {spending.isError && (
        <AnalyticsError
          error={spending.error}
          // The cause is usually the same for both reports: one "Riprova" tries both again.
          onRetry={() => {
            void spending.refetch();
            if (cashflow.isError) void cashflow.refetch();
          }}
          retrying={spending.isFetching}
        />
      )}

      <div className="grid gap-5 sm:grid-cols-3">
        <Kpi label="Speso nel mese" state={spending.status} skeleton="h-9 w-36">
          {report && (
            <p className="mt-1 font-display text-3xl font-bold tracking-tight text-ink-900" data-testid="month-spending">
              <Amount money={report.total} display />
            </p>
          )}
        </Kpi>
        <Kpi label="Pagamenti" state={spending.status} skeleton="h-9 w-16">
          {report && (
            <p className="mt-1 font-display text-3xl font-bold tracking-tight text-ink-900 tabular-nums" data-testid="month-payments">
              {paymentCount(report)}
            </p>
          )}
        </Kpi>
        <Kpi label="Categoria principale" state={spending.status} skeleton="h-8 w-40">
          {report && (
            <p className="mt-1 truncate font-display text-2xl font-bold tracking-tight text-ink-900" data-testid="month-top-category">
              {top ? (categoryOf(top.category)?.label ?? top.category) : '—'}
            </p>
          )}
        </Kpi>
      </div>

      {/* grid-cols-1, not the implicit column: an "auto" column cannot be narrower than the chart's SVG,
          whose width in pixels comes from a ResizeObserver; when the window narrowed, the column kept the
          old width, the observer saw no change, and the page overflowed sideways. */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-5">
        <Card className="p-6 lg:col-span-2">
          <SectionHeading title="Spese per categoria" />
          <div className="mt-5">
            {spending.isPending && (
              <div className="space-y-5">
                {[0, 1, 2, 3].map((row) => (
                  <Skeleton key={row} className="h-10 w-full" />
                ))}
              </div>
            )}
            {spending.isError && <p className="py-6 text-center text-sm text-ink-500">Dati non disponibili: vedi il messaggio in alto.</p>}
            {report && empty && (
              <EmptyState
                icon={ChartPie}
                title={empty === 'NO_MOVEMENTS' ? 'Nessun movimento per il periodo selezionato' : 'Nessuna spesa nel periodo selezionato'}
                action={
                  <ButtonLink to="/movimenti" variant="secondary" icon={ReceiptText}>
                    Apri l’estratto
                  </ButtonLink>
                }
              >
                {empty === 'NO_MOVEMENTS'
                  ? 'In questo mese non ci sono né entrate né uscite.'
                  : empty === 'ONLY_INCOME'
                    ? 'In questo mese ci sono solo entrate: qui compaiono i bonifici in uscita, per categoria.'
                    : 'Qui compaiono i bonifici in uscita del mese, raggruppati per categoria.'}
              </EmptyState>
            )}
            {report && !empty && <CategoryBars report={report} />}
          </div>
        </Card>

        <Card className="p-6 lg:col-span-3">
          <SectionHeading title={`Entrate e uscite, ultimi ${CASHFLOW_MONTHS} mesi`} />
          <div className="mt-5">
            {cashflow.isPending && <Skeleton className="h-56 w-full" />}
            {cashflow.isError &&
              (spending.isError ? (
                <p className="py-6 text-center text-sm text-ink-500">Dati non disponibili: vedi il messaggio in alto.</p>
              ) : (
                <AnalyticsError error={cashflow.error} onRetry={() => void cashflow.refetch()} retrying={cashflow.isFetching} />
              ))}
            {cashflow.data && <CashflowChart report={cashflow.data} selected={month} />}
          </div>
        </Card>
      </div>
    </>
  );
}

/** A figure of the month: a skeleton while loading, a dash after a failure, never a skeleton forever. */
function Kpi({ label, state, skeleton, children }: { label: string; state: 'pending' | 'error' | 'success'; skeleton: string; children: ReactNode }) {
  return (
    <Card className="p-5">
      <p className="text-xs font-medium tracking-wide text-ink-500 uppercase">{label}</p>
      {state === 'pending' && <Skeleton className={`mt-2 ${skeleton}`} />}
      {state === 'error' && (
        <p className="mt-1 font-display text-3xl font-bold text-ink-400">
          <span aria-hidden>—</span>
          <span className="sr-only">non disponibile</span>
        </p>
      )}
      {state === 'success' && children}
    </Card>
  );
}
