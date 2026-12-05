import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Plus, ReceiptText, Send, Wallet, X } from 'lucide-react';
import { useRef, useState, type FormEvent } from 'react';
import { ApiError } from '../../shared/api/client';
import type { Account } from '../../shared/api/types';
import { isFinalStatus } from '../../shared/pending/pendingOperations';
import { formatDate } from '../../shared/time/rome';
import { AccountNumber, Alert, Amount, Badge, Button, ButtonLink, Card, EmptyState, Field, IconButton, Input, Skeleton, cn, useToast } from '../../shared/ui';
import { useAuth } from '../auth/AuthContext';
import { PRODUCTS, STATUS, productCaption, productIcon } from './accountText';
import { useAccounts } from './queries';

const MAX_ACCOUNTS = 5;

export function AccountsPage() {
  const accounts = useAccounts();
  const [opening, setOpening] = useState(false);
  const count = accounts.data?.length ?? 0;
  const atLimit = count >= MAX_ACCOUNTS;

  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-ink-500">
          {accounts.isPending ? 'Caricamento dei conti…' : count === 1 ? '1 conto' : `${count} conti`}
          {atLimit && ' · hai raggiunto il massimo di 5 conti'}
        </p>
        <Button icon={Plus} onClick={() => setOpening(true)} disabled={opening || atLimit || accounts.isPending}>
          Apri un conto
        </Button>
      </div>

      {opening && <OpenAccountForm onClose={() => setOpening(false)} />}

      {accounts.isError && (
        <Alert tone="error" title="Non riusciamo a caricare i tuoi conti">
          {accounts.error.message}
        </Alert>
      )}

      {accounts.isPending && (
        <div className="grid gap-5 sm:grid-cols-2 xl:grid-cols-3">
          {[0, 1].map((card) => (
            <Card key={card} className="space-y-4 p-6">
              <Skeleton className="h-5 w-32" />
              <Skeleton className="h-9 w-44" />
              <Skeleton className="h-4 w-48" />
              <Skeleton className="h-10 w-full" />
            </Card>
          ))}
        </div>
      )}

      {/* One way to open an account: the button at the top of the page. The empty state explains, it
          does not repeat the action. */}
      {accounts.data?.length === 0 && !opening && (
        <Card>
          <EmptyState icon={Wallet} title="Non hai ancora un conto">
            Con un conto corrente puoi ricevere e inviare bonifici. Aprilo con «Apri un conto»: è immediato.
          </EmptyState>
        </Card>
      )}

      {accounts.data && accounts.data.length > 0 && (
        <ul className="grid gap-5 sm:grid-cols-2 xl:grid-cols-3">
          {accounts.data.map((account) => (
            <li key={account.id}>
              <AccountCard account={account} />
            </li>
          ))}
        </ul>
      )}
    </>
  );
}

function AccountCard({ account }: { account: Account }) {
  const Icon = productIcon(account);
  const status = STATUS[account.status];
  const usable = account.status === 'ACTIVE';
  return (
    <Card className="flex h-full flex-col p-6 transition-shadow hover:shadow-pop">
      <div className="flex items-start justify-between gap-3">
        <div className="flex min-w-0 items-center gap-3">
          <span className="flex size-10 shrink-0 items-center justify-center rounded-full bg-accent-50 text-accent-600">
            <Icon className="size-5" aria-hidden />
          </span>
          <div className="min-w-0">
            <h2 className="truncate font-sans text-base font-semibold tracking-normal text-ink-900">{account.displayName}</h2>
            <p className="text-xs text-ink-500">{productCaption(account) ?? `In ${account.currency === 'EUR' ? 'euro' : account.currency}`}</p>
          </div>
        </div>
        <Badge tone={status.tone}>{status.label}</Badge>
      </div>

      <p className="mt-6 text-xs font-medium tracking-wide text-ink-500 uppercase">Saldo</p>
      <p className="font-display text-3xl font-bold tracking-tight text-ink-900">
        <Amount money={account.balance} display />
      </p>

      <div className="mt-4 flex items-center justify-between gap-2 border-t border-line pt-3">
        <AccountNumber value={account.accountNumber} />
        <span className="text-xs text-ink-500">dal {formatDate(account.openedAt)}</span>
      </div>

      <div className="mt-5 grid grid-cols-2 gap-3">
        <ButtonLink to={`/movimenti?conto=${account.id}`} variant="secondary" icon={ReceiptText}>
          Movimenti
        </ButtonLink>
        <ButtonLink
          to={`/bonifici?da=${account.id}`}
          icon={Send}
          aria-disabled={!usable || undefined}
          tabIndex={usable ? undefined : -1}
          className={cn(!usable && 'pointer-events-none opacity-40')}
        >
          Bonifico
        </ButtonLink>
      </div>
      {!usable && <p className="mt-3 text-xs text-ink-500">Da un conto {status.label.toLowerCase()} non si possono disporre bonifici.</p>}
    </Card>
  );
}

/**
 * Opening an account is an operation with an idempotency key (API §8.1). The key is created when
 * the person confirms and kept for a retry of the same request; changing a field makes it a new
 * operation with a new key.
 */
function OpenAccountForm({ onClose }: { onClose: () => void }) {
  const { client } = useAuth();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [product, setProduct] = useState<'CHECKING' | 'SAVINGS'>('CHECKING');
  const [displayName, setDisplayName] = useState('');
  const attempt = useRef<{ key: string; fingerprint: string } | null>(null);

  const open = useMutation({
    mutationFn: async () => {
      const body = JSON.stringify({ product, ...(displayName.trim() ? { displayName: displayName.trim() } : {}) });
      if (attempt.current?.fingerprint !== body) {
        attempt.current = { key: crypto.randomUUID(), fingerprint: body };
      }
      try {
        return await client.request<Account>('/api/v1/accounts', {
          method: 'POST',
          headers: { 'Idempotency-Key': attempt.current.key },
          body,
        });
      } catch (error) {
        // A final refusal ends this operation: a later attempt is a new one.
        if (error instanceof ApiError && isFinalStatus(error.status)) attempt.current = null;
        throw error;
      }
    },
    onSuccess: async (response) => {
      attempt.current = null;
      await queryClient.invalidateQueries({ queryKey: ['accounts'] });
      toast('success', `${response.body.displayName} aperto.`);
      onClose();
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!open.isPending) open.mutate();
  }

  return (
    <Card className="animate-rise p-6">
      <form onSubmit={submit} noValidate className="space-y-5">
        <div className="flex items-start justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold text-ink-900">Apri un nuovo conto</h2>
            <p className="text-sm text-ink-500">In euro, senza costi. Puoi avere fino a {MAX_ACCOUNTS} conti.</p>
          </div>
          <IconButton label="Chiudi" icon={X} onClick={onClose} />
        </div>

        <fieldset>
          <legend className="mb-2 text-sm font-semibold text-ink-900">Tipo di conto</legend>
          <div className="grid gap-3 sm:grid-cols-2">
            {(['CHECKING', 'SAVINGS'] as const).map((code) => {
              const { label, icon: Icon } = PRODUCTS[code];
              const selected = product === code;
              return (
                <label
                  key={code}
                  className={cn(
                    'flex cursor-pointer items-center gap-3 rounded-control border p-4 transition-colors',
                    'has-focus-visible:outline-2 has-focus-visible:outline-offset-2 has-focus-visible:outline-accent-600',
                    selected ? 'border-accent-600 bg-accent-50' : 'border-line-control hover:border-ink-500',
                  )}
                >
                  <input type="radio" name="product" value={code} checked={selected} onChange={() => setProduct(code)} className="sr-only" />
                  <Icon className={cn('size-5 shrink-0', selected ? 'text-accent-600' : 'text-ink-500')} aria-hidden />
                  <span className="text-sm font-semibold text-ink-900">{label}</span>
                </label>
              );
            })}
          </div>
        </fieldset>

        <Field label="Nome del conto" optional hint="Per riconoscerlo tra i tuoi conti, ad esempio “Vacanze”.">
          <Input value={displayName} onChange={(event) => setDisplayName(event.target.value)} maxLength={120} autoComplete="off" />
        </Field>

        {open.isError && <Alert tone="error">{open.error.message}</Alert>}

        <div className="flex flex-col-reverse gap-3 sm:flex-row sm:justify-end">
          <Button variant="secondary" onClick={onClose} disabled={open.isPending}>
            Annulla
          </Button>
          <Button type="submit" loading={open.isPending}>
            Apri il conto
          </Button>
        </div>
      </form>
    </Card>
  );
}
