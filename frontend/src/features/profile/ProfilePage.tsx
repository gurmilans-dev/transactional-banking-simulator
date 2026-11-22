import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Eye, EyeOff, LogOut, Pencil, ShieldCheck } from 'lucide-react';
import { useState, type FormEvent, type ReactNode } from 'react';
import { ApiError } from '../../shared/api/client';
import type { User } from '../../shared/api/types';
import { formatDate } from '../../shared/time/rome';
import { Alert, Badge, Button, Card, Field, Input, useToast } from '../../shared/ui';
import { useAuth } from '../auth/AuthContext';

const ROLE_LABELS: Record<string, string> = { CUSTOMER: 'Cliente', OPERATOR: 'Operatore', ADMIN: 'Amministratore' };
const MIN_PASSWORD = 12;

function Detail({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1 py-4 sm:flex-row sm:items-center sm:justify-between sm:gap-6">
      <dt className="text-sm text-ink-500">{label}</dt>
      <dd className="text-sm font-medium text-ink-900">{children}</dd>
    </div>
  );
}

/** Who is signed in, as the bank knows them, and what they can change: their name and their password. */
export function ProfilePage() {
  const { user, logout } = useAuth();
  const queryClient = useQueryClient();
  if (!user) return null;

  return (
    <div className="mx-auto max-w-2xl space-y-6">
      <Card className="p-6 sm:p-8">
        <h2 className="text-lg font-semibold text-ink-900">I tuoi dati</h2>
        <dl className="mt-2 divide-y divide-line">
          <NameDetail user={user} />
          <Detail label="Email">{user.email}</Detail>
          <Detail label="Profilo">
            <span className="flex flex-wrap gap-1.5 sm:justify-end">
              {user.roles.map((role) => (
                <Badge key={role} tone="accent">
                  {ROLE_LABELS[role] ?? role}
                </Badge>
              ))}
            </span>
          </Detail>
          <Detail label="Cliente dal">{formatDate(user.createdAt)}</Detail>
        </dl>
        <p className="mt-2 border-t border-line pt-4 text-xs leading-relaxed text-ink-500">
          Chi ti invia un bonifico vede il tuo nome e l’iniziale del cognome, mai il nome completo.
        </p>
      </Card>

      <PasswordCard />

      <Card className="flex flex-col items-start gap-4 p-6 sm:flex-row sm:items-center sm:justify-between sm:p-8">
        <div>
          <h2 className="text-lg font-semibold text-ink-900">Esci da questo dispositivo</h2>
          <p className="text-sm text-ink-500">La sessione viene chiusa e revocata sul server.</p>
        </div>
        <Button
          variant="danger"
          icon={LogOut}
          onClick={() => {
            queryClient.clear();
            void logout();
          }}
        >
          Esci
        </Button>
      </Card>
    </div>
  );
}

/** The name, shown or edited in place. */
function NameDetail({ user }: { user: User }) {
  const { client, setUser } = useAuth();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [fullName, setFullName] = useState(user.fullName);
  const [error, setError] = useState<string | null>(null);

  const save = useMutation({
    mutationFn: async () => (await client.request<User>('/api/v1/me', { method: 'PATCH', body: JSON.stringify({ fullName: fullName.trim() }) })).body,
    onSuccess: (updated) => {
      setUser(updated);
      setEditing(false);
      toast('success', 'Nome aggiornato.');
    },
    onError: (failure) => setError(failure.message),
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    if (fullName.trim().length < 2) {
      setError('Scrivi nome e cognome.');
      return;
    }
    if (fullName.trim() === user.fullName) {
      setEditing(false);
      return;
    }
    if (!save.isPending) save.mutate();
  }

  if (!editing) {
    return (
      <Detail label="Nome e cognome">
        <span className="flex items-center gap-2 sm:justify-end">
          {user.fullName}
          <Button
            variant="ghost"
            size="sm"
            icon={Pencil}
            onClick={() => {
              setFullName(user.fullName);
              setError(null);
              setEditing(true);
            }}
          >
            Modifica
          </Button>
        </span>
      </Detail>
    );
  }
  return (
    <form onSubmit={submit} noValidate className="space-y-3 py-4">
      <Field label="Nome e cognome" error={error}>
        <Input value={fullName} onChange={(event) => setFullName(event.target.value)} autoComplete="name" maxLength={120} autoFocus />
      </Field>
      <div className="flex gap-3">
        <Button type="submit" loading={save.isPending}>
          Salva il nome
        </Button>
        <Button variant="secondary" disabled={save.isPending} onClick={() => setEditing(false)}>
          Annulla
        </Button>
      </div>
    </form>
  );
}

/**
 * Changing the password ends every session, on every device, this one included (FR-ID-07): after
 * the change the person signs in again with the new password.
 */
function PasswordCard() {
  const { client, endSession } = useAuth();
  const queryClient = useQueryClient();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [repeat, setRepeat] = useState('');
  const [show, setShow] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [failure, setFailure] = useState<string | null>(null);

  const change = useMutation({
    mutationFn: () =>
      client.request('/api/v1/me/password', { method: 'POST', body: JSON.stringify({ currentPassword: current, newPassword: next }) }),
    onSuccess: async () => {
      queryClient.clear();
      await endSession('passwordChanged');
    },
    onError: (error) => {
      if (error instanceof ApiError && error.code === 'CURRENT_PASSWORD_INCORRECT') {
        setErrors({ current: error.message });
      } else if (error instanceof ApiError && error.code === 'LOGIN_TEMPORARILY_LOCKED' && error.retryAfterSeconds) {
        setFailure(`Troppi tentativi non riusciti: riprova tra circa ${Math.ceil(error.retryAfterSeconds / 60)} minuti.`);
      } else {
        setFailure(error.message);
      }
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    setFailure(null);
    const found: Record<string, string> = {};
    if (!current) found.current = 'Scrivi la password attuale.';
    if (next.length < MIN_PASSWORD) found.next = `Almeno ${MIN_PASSWORD} caratteri: una frase è più facile da ricordare.`;
    else if (next === current) found.next = 'Scegli una password diversa da quella attuale.';
    if (repeat !== next) found.repeat = 'Le due password non coincidono.';
    setErrors(found);
    if (Object.keys(found).length === 0 && !change.isPending) change.mutate();
  }

  const type = show ? 'text' : 'password';
  return (
    <Card className="p-6 sm:p-8">
      <div className="flex items-start gap-3">
        <ShieldCheck className="mt-0.5 size-5 shrink-0 text-accent-600" aria-hidden />
        <div>
          <h2 className="text-lg font-semibold text-ink-900">Cambia la password</h2>
          <p className="text-sm text-ink-500">
            Dopo il cambio tutte le sessioni vengono chiuse, anche questa: accederai di nuovo con la nuova password.
          </p>
        </div>
      </div>
      <form onSubmit={submit} noValidate className="mt-5 space-y-4">
        <Field label="Password attuale" error={errors.current}>
          <Input type={type} value={current} onChange={(event) => setCurrent(event.target.value)} autoComplete="current-password" />
        </Field>
        <Field label="Nuova password" error={errors.next} hint={`Almeno ${MIN_PASSWORD} caratteri.`}>
          <Input type={type} value={next} onChange={(event) => setNext(event.target.value)} autoComplete="new-password" />
        </Field>
        <Field label="Ripeti la nuova password" error={errors.repeat}>
          <Input type={type} value={repeat} onChange={(event) => setRepeat(event.target.value)} autoComplete="new-password" />
        </Field>
        {failure && <Alert tone="error">{failure}</Alert>}
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <Button variant="ghost" size="sm" icon={show ? EyeOff : Eye} aria-pressed={show} onClick={() => setShow((value) => !value)}>
            {show ? 'Nascondi le password' : 'Mostra le password'}
          </Button>
          <Button type="submit" loading={change.isPending}>
            Cambia la password
          </Button>
        </div>
      </form>
    </Card>
  );
}
