import { useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, ArrowRight, CircleCheck, Hourglass, Info, ReceiptText, Send, Wallet } from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent, type ReactNode, type Ref } from 'react';
import { useSearchParams } from 'react-router';
import { ApiError, NetworkError } from '../../shared/api/client';
import type { Account, CreateTransferRequest, Payee, Transfer } from '../../shared/api/types';
import { CATEGORIES, categoryOf } from '../../shared/categories';
import { formatAccountNumber, isValidAccountNumber, normalizeAccountNumber } from '../../shared/money/accountNumber';
import { formatMoney, fromMinor, parseAmount, toMinor } from '../../shared/money/money';
import { isFinalStatus, removePending, savePending } from '../../shared/pending/pendingOperations';
import { formatDateTime } from '../../shared/time/rome';
import { Alert, Amount, Button, ButtonLink, Card, CopyButton, EmptyState, Field, Input, Select, Skeleton, Stepper, cn } from '../../shared/ui';
import { useAccounts } from '../accounts/queries';
import { useAuth } from '../auth/AuthContext';
import { PENDING_LABELS, PendingOperationsPanel } from './PendingOperationsPanel';
import { usePendingOperations } from './usePendingOperations';

const STEPS = ['Dati', 'Verifica', 'Conferma', 'Esito'];
const MAX_ATTEMPTS = 3;
// A customer sends money for these reasons; a salary is something received.
const FORM_CATEGORIES = CATEGORIES.filter((category) => category.code !== 'SALARY');

type Step =
  | { name: 'form' }
  | { name: 'review'; request: CreateTransferRequest; payee: Payee }
  | { name: 'confirm'; request: CreateTransferRequest; payee: Payee }
  | { name: 'done'; transfer: Transfer }
  | { name: 'uncertain'; key: string };

const STEP_INDEX: Record<Step['name'], number> = { form: 0, review: 1, confirm: 2, done: 3, uncertain: 3 };

/**
 * A transfer in four steps: the data, their check against the bank (who the payee is), the
 * confirmation, the outcome.
 *
 * The money moves at most once (API §8.4): the idempotency key is created when the person confirms
 * and is reused by every attempt of that operation; a minimal record is saved before sending; and
 * when no final answer arrives, the outcome is checked with the bank, never assumed and never
 * turned into a second transfer.
 */
export function TransferPage() {
  const { client, user } = useAuth();
  const queryClient = useQueryClient();
  const [params] = useSearchParams();
  const accounts = useAccounts();
  const pending = usePendingOperations();

  const [step, setStep] = useState<Step>({ name: 'form' });
  const [sourceAccountId, setSourceAccountId] = useState(params.get('da') ?? '');
  const [destination, setDestination] = useState('');
  const [amount, setAmount] = useState('');
  const [description, setDescription] = useState('');
  const [category, setCategory] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [failure, setFailure] = useState<string | null>(null);
  const [acknowledgedPending, setAcknowledgedPending] = useState(false);
  const [checkingPayee, setCheckingPayee] = useState(false);
  const [attempt, setAttempt] = useState(0);
  // A ref, not state: two clicks in the same tick must not both pass the check.
  const inFlight = useRef(false);

  const usable = accounts.data?.filter((account) => account.status === 'ACTIVE') ?? [];
  const source = usable.find((account) => account.id === sourceAccountId) ?? usable[0];

  // Each step starts at its heading, for the keyboard and for screen readers.
  const stepHeading = useRef<HTMLHeadingElement>(null);
  const shownStep = useRef(step.name);
  useEffect(() => {
    if (shownStep.current === step.name) return;
    shownStep.current = step.name;
    // The focus moves to the step, the view to the top: the progress of the four steps stays visible.
    stepHeading.current?.focus({ preventScroll: true });
    window.scrollTo(0, 0);
  }, [step.name]);

  const uncertainView = step.name === 'uncertain' ? pending.views.find((view) => view.record.key === step.key) : undefined;
  const executedLater = uncertainView?.state === 'executed';
  useEffect(() => {
    if (executedLater) void queryClient.invalidateQueries({ queryKey: ['accounts'] });
  }, [executedLater, queryClient]);

  async function review(event: FormEvent) {
    event.preventDefault();
    if (!source || checkingPayee) return;
    setFailure(null);
    const found: Record<string, string> = {};
    const parsed = parseAmount(amount);
    if (!parsed.ok) {
      found.amount = {
        format: 'Scrivi un importo, ad esempio 25,50.',
        scale: 'Al massimo 2 decimali.',
        zero: 'L’importo deve essere maggiore di zero.',
      }[parsed.reason];
    }
    if (!isValidAccountNumber(destination)) {
      found.destination = 'Numero di conto non valido: controlla le cifre.';
    } else if (normalizeAccountNumber(destination) === source.accountNumber) {
      found.destination = 'È lo stesso conto di addebito: scegli un altro beneficiario.';
    }
    if (description.length > 140) {
      found.description = 'Al massimo 140 caratteri.';
    }
    setErrors(found);
    if (Object.keys(found).length > 0 || !parsed.ok) return;

    setCheckingPayee(true);
    try {
      const payee = (await client.request<Payee>(`/api/v1/payees/${normalizeAccountNumber(destination)}`)).body;
      if (!payee.canReceive) {
        setErrors({ destination: 'Questo conto non può ricevere bonifici.' });
        return;
      }
      setStep({
        name: 'review',
        payee,
        request: {
          sourceAccountId: source.id,
          destinationAccountNumber: normalizeAccountNumber(destination),
          amount: { amount: parsed.amount, currency: source.currency },
          ...(description.trim() ? { description: description.trim() } : {}),
          ...(category ? { category } : {}),
        },
      });
    } catch (error) {
      const notFound = error instanceof ApiError && error.status === 404;
      setErrors({
        destination: notFound ? 'Nessun conto ha questo numero.' : error instanceof Error ? error.message : 'Verifica non riuscita.',
      });
    } finally {
      setCheckingPayee(false);
    }
  }

  async function send(request: CreateTransferRequest) {
    if (!user || inFlight.current) return;
    inFlight.current = true;
    const key = crypto.randomUUID();
    savePending(localStorage, user.id, { key, operation: 'transfers.create', createdAt: Date.now() });
    try {
      for (let number = 1; number <= MAX_ATTEMPTS; number++) {
        setAttempt(number);
        try {
          const response = await client.request<Transfer>('/api/v1/transfers', {
            method: 'POST',
            headers: { 'Idempotency-Key': key },
            body: JSON.stringify(request),
          });
          removePending(localStorage, user.id, key);
          await queryClient.invalidateQueries({ queryKey: ['accounts'] });
          setStep({ name: 'done', transfer: response.body });
          return;
        } catch (error) {
          if (error instanceof ApiError && isFinalStatus(error.status)) {
            // A final refusal: nothing moved, the operation is over.
            removePending(localStorage, user.id, key);
            setFailure(error.message);
            setStep({ name: 'form' });
            return;
          }
          const retryable = error instanceof NetworkError || (error instanceof ApiError && [409, 503].includes(error.status));
          if (!retryable || number === MAX_ATTEMPTS) break;
          await new Promise((resolve) => setTimeout(resolve, 1000 * number));
        }
      }
      // No final answer. The record stays; the outcome is checked, the transfer is not sent again.
      setStep({ name: 'uncertain', key });
      pending.refresh();
    } finally {
      inFlight.current = false;
      setAttempt(0);
    }
  }

  function startOver() {
    setDestination('');
    setAmount('');
    setDescription('');
    setCategory('');
    setErrors({});
    setFailure(null);
    setAcknowledgedPending(false);
    setStep({ name: 'form' });
  }

  if (accounts.isPending) {
    return (
      <Card className="mx-auto max-w-2xl space-y-5 p-6">
        <Skeleton className="h-7 w-full" />
        <Skeleton className="h-11 w-full" />
        <Skeleton className="h-11 w-full" />
        <Skeleton className="h-11 w-full" />
      </Card>
    );
  }
  if (accounts.isError) {
    return (
      <Alert tone="error" title="Non riusciamo a caricare i tuoi conti">
        {accounts.error.message}
      </Alert>
    );
  }
  if (!source) {
    return (
      <Card className="mx-auto max-w-2xl">
        <EmptyState icon={Wallet} title="Serve un conto attivo" action={<ButtonLink to="/conti">Vai ai conti</ButtonLink>}>
          Per disporre un bonifico ti serve un conto attivo da cui addebitarlo.
        </EmptyState>
      </Card>
    );
  }

  const otherPending = pending.views.filter((view) => step.name !== 'uncertain' || view.record.key !== step.key);
  const sending = attempt > 0;

  return (
    <div className="mx-auto max-w-2xl space-y-6">
      <Stepper steps={STEPS} current={STEP_INDEX[step.name]} />
      <PendingOperationsPanel views={otherPending} onDismiss={pending.dismiss} />

      {step.name === 'form' && (
        <Card className="p-6 sm:p-8">
          <form className="space-y-5" onSubmit={review} noValidate>
            <StepHeading ref={stepHeading} title="Dati del bonifico" subtitle="Bonifico immediato in euro verso un conto FlowBank." />

            <Field label="Dal conto">
              <Select value={source.id} onChange={(event) => setSourceAccountId(event.target.value)}>
                {usable.map((account) => (
                  <option key={account.id} value={account.id}>
                    {account.displayName} · {formatMoney(account.balance)}
                  </option>
                ))}
              </Select>
            </Field>

            <Field label="Numero di conto del beneficiario" error={errors.destination} hint="16 caratteri: FB seguito da 14 cifre.">
              <Input
                value={destination}
                onChange={(event) => setDestination(event.target.value)}
                placeholder="FB00 0000 0000 0000"
                autoComplete="off"
                autoCapitalize="characters"
                spellCheck={false}
                className="font-mono tracking-wide"
              />
            </Field>

            <Field label="Importo" error={errors.amount} hint={`Disponibile: ${formatMoney(source.balance)}`}>
              <Input
                value={amount}
                onChange={(event) => setAmount(event.target.value)}
                inputMode="decimal"
                placeholder="0,00"
                autoComplete="off"
                className="text-lg font-semibold tabular-nums sm:text-lg"
                trailing={<span className="pr-3 text-base font-semibold">€</span>}
              />
            </Field>

            <Field label="Causale" optional error={errors.description} hint={`${description.length}/140 caratteri`}>
              <Input value={description} onChange={(event) => setDescription(event.target.value)} maxLength={140} autoComplete="off" />
            </Field>

            <Field label="Categoria" optional hint="Serve a te, per ritrovare la spesa nell’estratto.">
              <Select value={category} onChange={(event) => setCategory(event.target.value)}>
                <option value="">Nessuna categoria</option>
                {FORM_CATEGORIES.map((option) => (
                  <option key={option.code} value={option.code}>
                    {option.label}
                  </option>
                ))}
              </Select>
            </Field>

            {pending.unresolved.length > 0 && (
              <Alert tone="warning" title="Un bonifico precedente ha un esito da verificare">
                <label className="mt-1 flex cursor-pointer items-start gap-2.5">
                  <input
                    type="checkbox"
                    checked={acknowledgedPending}
                    onChange={(event) => setAcknowledgedPending(event.target.checked)}
                    className="mt-0.5 size-4 accent-accent-600"
                  />
                  Ho capito: questo è un bonifico nuovo, in più rispetto a quello in verifica.
                </label>
              </Alert>
            )}
            {failure && (
              <Alert tone="error" title="Il bonifico non è stato eseguito">
                {failure}
              </Alert>
            )}

            <Button
              type="submit"
              size="lg"
              className="w-full"
              loading={checkingPayee}
              disabled={pending.unresolved.length > 0 && !acknowledgedPending}
            >
              {checkingPayee ? 'Verifica del beneficiario…' : 'Continua'}
              {!checkingPayee && <ArrowRight className="size-4" aria-hidden />}
            </Button>
          </form>
        </Card>
      )}

      {step.name === 'review' && (
        <ReviewStep
          ref={stepHeading}
          request={step.request}
          payee={step.payee}
          source={source}
          ownAccount={accounts.data.some((account) => account.accountNumber === step.payee.accountNumber)}
          onBack={() => setStep({ name: 'form' })}
          onContinue={() => setStep({ name: 'confirm', request: step.request, payee: step.payee })}
        />
      )}

      {step.name === 'confirm' && (
        <Card className="p-6 text-center sm:p-10">
          <StepHeading ref={stepHeading} title="Conferma il bonifico" centered />
          <p className="mt-6 text-sm text-ink-500">Stai per inviare</p>
          <p className="mt-1 font-display text-5xl font-bold tracking-tight text-ink-900">
            <Amount money={step.request.amount} display />
          </p>
          <p className="mt-3 text-base text-ink-700">
            a <strong className="font-semibold text-ink-900">{step.payee.holderName}</strong>
          </p>
          <p className="font-mono text-xs text-ink-500">{formatAccountNumber(step.payee.accountNumber)}</p>
          <p className="mx-auto mt-6 flex max-w-sm items-start gap-2 text-left text-xs leading-relaxed text-ink-500">
            <Info className="mt-0.5 size-3.5 shrink-0" aria-hidden />
            Il bonifico è immediato: una volta confermato, l’importo viene addebitato su {source.displayName} e non può essere annullato da qui.
          </p>
          <div className="mt-8 flex flex-col-reverse gap-3 sm:flex-row sm:justify-center">
            <Button variant="secondary" size="lg" icon={ArrowLeft} disabled={sending} onClick={() => setStep({ name: 'review', request: step.request, payee: step.payee })}>
              Indietro
            </Button>
            <Button size="lg" icon={Send} loading={sending} onClick={() => void send(step.request)} className="sm:min-w-56">
              {sending ? 'Invio in corso…' : 'Conferma e invia'}
            </Button>
          </div>
          <p role="status" className="mt-4 min-h-5 text-xs text-ink-500">
            {attempt > 1 && `Nessuna risposta: nuovo tentativo ${attempt} di ${MAX_ATTEMPTS}, sempre per lo stesso bonifico.`}
          </p>
        </Card>
      )}

      {step.name === 'done' && (
        <Receipt ref={stepHeading} transfer={step.transfer} accounts={accounts.data} onNew={startOver} />
      )}

      {step.name === 'uncertain' &&
        (executedLater && uncertainView?.transfer ? (
          <Receipt ref={stepHeading} transfer={uncertainView.transfer} accounts={accounts.data} onNew={startOver} verified />
        ) : (
          <Card className="p-6 text-center sm:p-10">
            <div
              className={cn(
                'mx-auto flex size-14 items-center justify-center rounded-full',
                uncertainView?.state === 'notExecuted' ? 'bg-info-50 text-info-700' : 'bg-warning-50 text-warning-800',
              )}
            >
              <Hourglass className="size-6" aria-hidden />
            </div>
            <StepHeading
              ref={stepHeading}
              centered
              title={uncertainView?.state === 'notExecuted' ? 'Bonifico non eseguito' : executedLater ? 'Bonifico eseguito' : 'Esito da verificare'}
            />
            <p role="status" className="mt-2 text-sm font-semibold text-ink-900">
              {PENDING_LABELS[uncertainView?.state ?? 'unchecked']}
            </p>
            <p className="mx-auto mt-3 max-w-md text-sm leading-relaxed text-ink-500">
              {uncertainView?.state === 'notExecuted'
                ? 'La banca conferma che il bonifico non è partito e non partirà più. Nessun addebito sul tuo conto.'
                : uncertainView?.state === 'expired'
                  ? 'È passato troppo tempo per una verifica automatica: l’estratto conto dice se il bonifico è stato addebitato.'
                  : executedLater
                    ? 'La banca conferma che il bonifico è stato eseguito una sola volta.'
                    : 'Non abbiamo ricevuto una risposta definitiva. Stiamo verificando con la banca: il bonifico non viene inviato una seconda volta. Non disporlo di nuovo finché la verifica non è conclusa.'}
            </p>
            <div className="mt-8 flex flex-col gap-3 sm:flex-row sm:justify-center">
              {uncertainView?.state === 'notExecuted' && (
                <Button
                  size="lg"
                  onClick={() => {
                    pending.dismiss(step.key);
                    setStep({ name: 'form' });
                  }}
                >
                  Disponi di nuovo
                </Button>
              )}
              <ButtonLink to={`/movimenti?conto=${source.id}`} variant="secondary" size="lg" icon={ReceiptText}>
                Vai all’estratto
              </ButtonLink>
            </div>
          </Card>
        ))}
    </div>
  );
}

function StepHeading({
  ref,
  title,
  subtitle,
  centered = false,
}: {
  ref: Ref<HTMLHeadingElement>;
  title: string;
  subtitle?: string;
  centered?: boolean;
}) {
  return (
    <div className={cn(centered && 'text-center')}>
      <h2 ref={ref} tabIndex={-1} className={cn('text-xl font-bold text-ink-900 outline-none', centered && 'mt-4')}>
        {title}
      </h2>
      {subtitle && <p className="mt-1 text-sm text-ink-500">{subtitle}</p>}
    </div>
  );
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex items-baseline justify-between gap-6 py-3">
      <dt className="shrink-0 text-sm text-ink-500">{label}</dt>
      <dd className="min-w-0 text-right text-sm font-medium text-ink-900">{children}</dd>
    </div>
  );
}

/** Step 2: what the bank knows about the payee, and what the transfer does to the balance. */
function ReviewStep({
  ref,
  request,
  payee,
  source,
  ownAccount,
  onBack,
  onContinue,
}: {
  ref: Ref<HTMLHeadingElement>;
  request: CreateTransferRequest;
  payee: Payee;
  source: Account;
  ownAccount: boolean;
  onBack(): void;
  onContinue(): void;
}) {
  const after = toMinor(source.balance.amount) - toMinor(request.amount.amount);
  const category = categoryOf(request.category);
  return (
    <Card className="p-6 sm:p-8">
      <StepHeading ref={ref} title="Verifica i dati" subtitle="Controlla il beneficiario prima di proseguire." />

      <div className="mt-5 rounded-control border border-line bg-canvas p-4">
        <p className="text-xs font-medium tracking-wide text-ink-500 uppercase">Beneficiario</p>
        <p className="mt-1 font-display text-2xl font-bold tracking-tight text-ink-900" data-testid="payee-name">
          {payee.holderName}
        </p>
        <p className="font-mono text-xs text-ink-500">{formatAccountNumber(payee.accountNumber)}</p>
        <p className="mt-2 text-xs leading-relaxed text-ink-500">
          {ownAccount
            ? 'È un tuo conto: questo bonifico è un giroconto.'
            : 'Per riservatezza la banca mostra il nome e l’iniziale del cognome. Se non corrisponde a chi vuoi pagare, torna indietro.'}
        </p>
      </div>

      <dl className="mt-3 divide-y divide-line">
        <Row label="Importo">
          <span className="text-base font-semibold">
            <Amount money={request.amount} />
          </span>
        </Row>
        <Row label="Dal conto">
          {source.displayName}
          <span className="block font-mono text-xs font-normal text-ink-500">{formatAccountNumber(source.accountNumber)}</span>
        </Row>
        <Row label="Saldo disponibile">
          <Amount money={source.balance} />
        </Row>
        <Row label="Saldo dopo il bonifico">
          <Amount money={{ amount: fromMinor(after), currency: source.currency }} className={cn(after < 0n && 'text-danger-700')} />
        </Row>
        {request.description && <Row label="Causale">{request.description}</Row>}
        {category && <Row label="Categoria">{category.label}</Row>}
      </dl>

      {after < 0n && (
        <div className="mt-4">
          <Alert tone="warning" title="L’importo supera il saldo disponibile">
            La banca rifiuterà il bonifico se sul conto non ci sono fondi sufficienti.
          </Alert>
        </div>
      )}

      <div className="mt-6 flex flex-col-reverse gap-3 sm:flex-row sm:justify-end">
        <Button variant="secondary" size="lg" icon={ArrowLeft} onClick={onBack}>
          Modifica
        </Button>
        <Button size="lg" onClick={onContinue}>
          Continua
          <ArrowRight className="size-4" aria-hidden />
        </Button>
      </div>
    </Card>
  );
}

/** Step 4: the transfer as the bank recorded it. */
function Receipt({
  ref,
  transfer,
  accounts,
  onNew,
  verified = false,
}: {
  ref: Ref<HTMLHeadingElement>;
  transfer: Transfer;
  accounts: Account[];
  onNew(): void;
  verified?: boolean;
}) {
  const sourceAccount = accounts.find((account) => account.accountNumber === transfer.source.accountNumber);
  const category = categoryOf(transfer.category);
  return (
    <Card className="p-6 sm:p-10">
      <div className="text-center">
        <div className="mx-auto flex size-14 animate-rise items-center justify-center rounded-full bg-credit-50 text-credit-700">
          <CircleCheck className="size-7" aria-hidden />
        </div>
        <StepHeading ref={ref} centered title="Bonifico eseguito" />
        <p className="mt-3 font-display text-4xl font-bold tracking-tight text-ink-900" data-testid="receipt-amount">
          <Amount money={transfer.amount} display />
        </p>
        <p className="mt-2 text-base text-ink-700">
          a <strong className="font-semibold text-ink-900">{transfer.destination.displayName}</strong>
        </p>
        {verified && <p className="mt-2 text-xs text-ink-500">Esito verificato con la banca: eseguito una sola volta.</p>}
      </div>

      <dl className="mt-8 divide-y divide-line border-y border-line">
        <Row label="Identificativo operazione">
          <span className="inline-flex items-center gap-1 font-mono text-xs font-normal break-all text-ink-700">
            {transfer.id}
            <CopyButton value={transfer.id} label="Copia l’identificativo dell’operazione" />
          </span>
        </Row>
        <Row label="Data e ora">{formatDateTime(transfer.postedAt)}</Row>
        <Row label="Dal conto">
          {sourceAccount?.displayName ?? transfer.source.displayName}
          <span className="block font-mono text-xs font-normal text-ink-500">{formatAccountNumber(transfer.source.accountNumber)}</span>
        </Row>
        <Row label="Conto del beneficiario">
          <span className="font-mono text-xs font-normal">{formatAccountNumber(transfer.destination.accountNumber)}</span>
        </Row>
        {transfer.description && <Row label="Causale">{transfer.description}</Row>}
        {category && <Row label="Categoria">{category.label}</Row>}
      </dl>

      <div className="mt-8 flex flex-col gap-3 sm:flex-row sm:justify-center">
        <ButtonLink to={sourceAccount ? `/movimenti?conto=${sourceAccount.id}` : '/movimenti'} size="lg" icon={ReceiptText}>
          Vai all’estratto
        </ButtonLink>
        <ButtonLink to="/conti" variant="secondary" size="lg" icon={Wallet}>
          Torna ai conti
        </ButtonLink>
        <Button variant="ghost" size="lg" onClick={onNew}>
          Nuovo bonifico
        </Button>
      </div>
    </Card>
  );
}
