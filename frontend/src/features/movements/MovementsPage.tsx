import { ListFilter, ReceiptText, Send, Wallet } from 'lucide-react';
import { useSearchParams } from 'react-router';
import type { Account, Movement } from '../../shared/api/types';
import { categoryOf } from '../../shared/categories';
import { formatDateTime } from '../../shared/time/rome';
import { AccountNumber, Alert, Amount, Badge, Button, ButtonLink, Card, EmptyState, Field, Input, Select, Skeleton, cn } from '../../shared/ui';
import { STATUS, productCaption } from '../accounts/accountText';
import { useAccounts, useMovements, type MovementFilters } from '../accounts/queries';
import { movementCounterparty, movementIcon, movementTitle } from './movementText';

const DIRECTIONS = [
  { value: '', label: 'Tutti' },
  { value: 'CREDIT', label: 'Entrate' },
  { value: 'DEBIT', label: 'Uscite' },
] as const;

const DAY = /^\d{4}-\d{2}-\d{2}$/;

/**
 * The statement, as the ledger keeps it: every line has the number of its entry on the account and
 * the balance after it. The account and the filters live in the address, so a reload or the back
 * button returns to the same view.
 */
export function MovementsPage() {
  const accounts = useAccounts();
  const [params, setParams] = useSearchParams();

  const account = accounts.data?.find((candidate) => candidate.id === params.get('conto')) ?? accounts.data?.[0];
  const direction = DIRECTIONS.find((option) => option.value === params.get('direzione'))?.value ?? '';
  const from = DAY.test(params.get('dal') ?? '') ? params.get('dal')! : '';
  const to = DAY.test(params.get('al') ?? '') ? params.get('al')! : '';
  const invalidRange = from !== '' && to !== '' && from > to;
  const filtered = direction !== '' || from !== '' || to !== '';

  const filters: MovementFilters = {
    ...(direction ? { direction } : {}),
    ...(from ? { from } : {}),
    ...(to ? { to } : {}),
  };
  const movements = useMovements(invalidRange ? undefined : account?.id, filters);
  const items = movements.data?.pages.flatMap((page) => page.items) ?? [];

  function update(name: string, value: string) {
    setParams(
      (current) => {
        const next = new URLSearchParams(current);
        if (value) next.set(name, value);
        else next.delete(name);
        return next;
      },
      { replace: true },
    );
  }

  function clearFilters() {
    setParams(account ? { conto: account.id } : {}, { replace: true });
  }

  if (accounts.isError) {
    return (
      <Alert tone="error" title="Non riusciamo a caricare i tuoi conti">
        {accounts.error.message}
      </Alert>
    );
  }
  if (accounts.isPending) {
    return (
      <Card className="space-y-4 p-6">
        <Skeleton className="h-6 w-48" />
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-10 w-full" />
      </Card>
    );
  }
  if (!account) {
    return (
      <Card>
        <EmptyState icon={Wallet} title="Non hai ancora un conto" action={<ButtonLink to="/conti">Apri un conto</ButtonLink>}>
          L’estratto mostra i movimenti dei tuoi conti: aprine uno per cominciare.
        </EmptyState>
      </Card>
    );
  }

  return (
    <>
      <Card className="p-5 sm:p-6">
        <div className="flex flex-col gap-5 sm:flex-row sm:items-end sm:justify-between">
          <div className="min-w-0 sm:w-80">
            {accounts.data.length > 1 ? (
              <Field label="Conto">
                <Select value={account.id} onChange={(event) => update('conto', event.target.value)}>
                  {accounts.data.map((option) => (
                    <option key={option.id} value={option.id}>
                      {option.displayName}
                    </option>
                  ))}
                </Select>
              </Field>
            ) : (
              <>
                <p className="text-sm font-semibold text-ink-900">{account.displayName}</p>
                {productCaption(account) && <p className="text-xs text-ink-500">{productCaption(account)}</p>}
              </>
            )}
            <div className="mt-2 flex items-center gap-2">
              <AccountNumber value={account.accountNumber} />
              {account.status !== 'ACTIVE' && <Badge tone={STATUS[account.status].tone}>{STATUS[account.status].label}</Badge>}
            </div>
          </div>
          <div className="sm:text-right">
            <p className="text-xs font-medium tracking-wide text-ink-500 uppercase">Saldo</p>
            <p className="font-display text-3xl font-bold tracking-tight text-ink-900" data-testid="account-balance">
              <Amount money={account.balance} display />
            </p>
          </div>
        </div>

        <div className="mt-6 flex flex-col gap-4 border-t border-line pt-5 lg:flex-row lg:items-end">
          <fieldset className="min-w-0">
            <legend className="mb-1.5 text-sm font-semibold text-ink-900">Mostra</legend>
            <div className="inline-flex rounded-control border border-line-strong bg-mist p-1">
              {DIRECTIONS.map((option) => (
                <label
                  key={option.value}
                  className={cn(
                    'flex h-9 cursor-pointer items-center rounded-md px-4 text-sm transition-colors',
                    'has-focus-visible:outline-2 has-focus-visible:outline-offset-2 has-focus-visible:outline-accent-600',
                    direction === option.value ? 'bg-surface font-semibold text-ink-900 shadow-card' : 'font-medium text-ink-500 hover:text-ink-900',
                  )}
                >
                  <input
                    type="radio"
                    name="direzione"
                    value={option.value}
                    checked={direction === option.value}
                    onChange={() => update('direzione', option.value)}
                    className="sr-only"
                  />
                  {option.label}
                </label>
              ))}
            </div>
          </fieldset>
          <div className="grid flex-1 grid-cols-2 gap-3 sm:max-w-sm">
            <Field label="Dal" error={invalidRange ? 'Dopo la data finale.' : null}>
              <Input type="date" value={from} max={to || undefined} onChange={(event) => update('dal', event.target.value)} />
            </Field>
            <Field label="Al">
              <Input type="date" value={to} min={from || undefined} onChange={(event) => update('al', event.target.value)} />
            </Field>
          </div>
          {filtered && (
            <Button variant="ghost" onClick={clearFilters}>
              Azzera filtri
            </Button>
          )}
        </div>
      </Card>

      <Card className="overflow-hidden">
        {movements.isError && (
          <div className="p-5">
            <Alert tone="error" title="Non riusciamo a caricare i movimenti">
              {movements.error.message}
            </Alert>
          </div>
        )}
        {(movements.isPending || invalidRange) && !movements.isError && (
          <div className="divide-y divide-line" aria-busy={!invalidRange}>
            {invalidRange ? (
              <EmptyState icon={ListFilter} title="Controlla le date">
                La data iniziale deve precedere quella finale.
              </EmptyState>
            ) : (
              [0, 1, 2, 3, 4].map((row) => (
                <div key={row} className="flex items-center gap-4 p-4">
                  <Skeleton className="size-10 rounded-full" />
                  <div className="flex-1 space-y-2">
                    <Skeleton className="h-4 w-48" />
                    <Skeleton className="h-3 w-64" />
                  </div>
                  <Skeleton className="h-5 w-20" />
                </div>
              ))
            )}
          </div>
        )}
        {movements.data && items.length === 0 && (
          <EmptyState
            icon={filtered ? ListFilter : ReceiptText}
            title={filtered ? 'Nessun movimento con questi filtri' : 'Ancora nessun movimento'}
            action={
              filtered ? (
                <Button variant="secondary" onClick={clearFilters}>
                  Azzera filtri
                </Button>
              ) : account.status === 'ACTIVE' ? (
                <ButtonLink to={`/bonifici?da=${account.id}`} icon={Send}>
                  Nuovo bonifico
                </ButtonLink>
              ) : undefined
            }
          >
            {filtered ? 'Prova ad allargare il periodo o a mostrare tutti i movimenti.' : 'I movimenti di questo conto compariranno qui, dal più recente.'}
          </EmptyState>
        )}
        {items.length > 0 && <Ledger account={account} items={items} />}
        {movements.data && items.length > 0 && (
          <div className="flex flex-col items-center gap-3 border-t border-line p-4">
            {movements.hasNextPage ? (
              <Button variant="secondary" onClick={() => void movements.fetchNextPage()} loading={movements.isFetchingNextPage}>
                Carica altri movimenti
              </Button>
            ) : (
              <p className="text-xs text-ink-500">
                {filtered ? 'Non ci sono altri movimenti con questi filtri.' : 'Hai visto tutti i movimenti di questo conto.'}
              </p>
            )}
          </div>
        )}
      </Card>
    </>
  );
}

/** A table where there is room for six columns, a list elsewhere: the same lines, the entry number always shown. */
function Ledger({ account, items }: { account: Account; items: Movement[] }) {
  return (
    <>
      <table className="hidden w-full text-sm xl:table">
        <caption className="sr-only">Movimenti di {account.displayName}, dal più recente</caption>
        <thead>
          <tr className="border-b border-line bg-canvas text-left text-xs font-semibold tracking-wide text-ink-500 uppercase">
            <th scope="col" className="py-3 pr-2 pl-6 text-right font-semibold">
              N.
            </th>
            <th scope="col" className="px-4 py-3 font-semibold">
              Data
            </th>
            <th scope="col" className="px-4 py-3 font-semibold">
              Descrizione
            </th>
            <th scope="col" className="px-4 py-3 font-semibold">
              Categoria
            </th>
            <th scope="col" className="px-4 py-3 text-right font-semibold">
              Importo
            </th>
            <th scope="col" className="py-3 pr-6 pl-4 text-right font-semibold">
              Saldo
            </th>
          </tr>
        </thead>
        <tbody className="divide-y divide-line">
          {items.map((movement) => {
            const category = categoryOf(movement.category);
            return (
              <tr key={movement.sequence} className="transition-colors hover:bg-canvas">
                <td className="py-3.5 pr-2 pl-6 text-right font-mono text-xs text-ink-500 tabular-nums">{movement.sequence}</td>
                <td className="px-4 py-3.5 whitespace-nowrap text-ink-700">{formatDateTime(movement.postedAt)}</td>
                <td className="max-w-0 px-4 py-3.5" style={{ width: '40%' }}>
                  <p className="truncate font-semibold text-ink-900">{movementTitle(movement)}</p>
                  <p className="truncate text-xs text-ink-500">{movementCounterparty(movement) ?? ' '}</p>
                </td>
                <td className="px-4 py-3.5">{category ? <Badge>{category.label}</Badge> : <span className="text-ink-400">—</span>}</td>
                <td className="px-4 py-3.5 text-right font-semibold text-ink-900">
                  <Amount money={movement.amount} direction={movement.direction} />
                </td>
                <td className="py-3.5 pr-6 pl-4 text-right text-ink-500">
                  <Amount money={movement.balanceAfter} />
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>

      <ul className="divide-y divide-line xl:hidden">
        {items.map((movement) => {
          const Icon = movementIcon(movement);
          const category = categoryOf(movement.category);
          return (
            <li key={movement.sequence} className="flex items-start gap-3 p-4">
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
                  {[movementCounterparty(movement), category?.label].filter(Boolean).join(' · ') || ' '}
                </p>
                <p className="mt-1 text-xs text-ink-500">
                  <span className="font-mono">n. {movement.sequence}</span> · {formatDateTime(movement.postedAt)}
                </p>
              </div>
              <div className="text-right">
                <p className="text-sm font-semibold text-ink-900">
                  <Amount money={movement.amount} direction={movement.direction} />
                </p>
                <p className="mt-1 text-xs text-ink-500">
                  saldo <Amount money={movement.balanceAfter} />
                </p>
              </div>
            </li>
          );
        })}
      </ul>
    </>
  );
}
