import { Eye, EyeOff } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { BrandMark } from '../../app/AppShell';
import { ApiError } from '../../shared/api/client';
import { Alert, Button, Field, Input } from '../../shared/ui';
import { useAuth } from './AuthContext';

const MIN_PASSWORD = 12;

/** Signing in and registering. On a wide screen, the left side says what makes this bank's ledger different. */
export function AuthPage() {
  const { login, register, notice } = useAuth();
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [fullName, setFullName] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    document.title = `${mode === 'login' ? 'Accedi' : 'Crea un account'} · Banking Simulator`;
  }, [mode]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    setFailure(null);
    const found: Record<string, string> = {};
    if (!/^\S+@\S+\.\S+$/.test(email.trim())) found.email = 'Scrivi un indirizzo email valido.';
    if (mode === 'register') {
      if (fullName.trim().length < 2) found.fullName = 'Scrivi nome e cognome.';
      if (password.length < MIN_PASSWORD) found.password = `Almeno ${MIN_PASSWORD} caratteri: una frase è più facile da ricordare.`;
    } else if (!password) {
      found.password = 'Scrivi la password.';
    }
    setErrors(found);
    if (Object.keys(found).length > 0) return;

    setBusy(true);
    try {
      if (mode === 'login') await login(email.trim(), password);
      else await register(email.trim(), password, fullName.trim());
    } catch (error) {
      const locked = error instanceof ApiError && error.code === 'LOGIN_TEMPORARILY_LOCKED' && error.retryAfterSeconds;
      setFailure(
        locked
          ? `Troppi tentativi non riusciti: l’accesso è sospeso per circa ${Math.ceil(error.retryAfterSeconds / 60)} minuti.`
          : error instanceof Error
            ? error.message
            : 'Errore imprevisto.',
      );
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="grid min-h-dvh lg:grid-cols-[minmax(0,5fr)_minmax(0,6fr)]">
      <aside className="relative hidden overflow-hidden bg-navy-900 p-12 text-white lg:flex lg:flex-col lg:justify-between">
        <div className="relative flex items-center gap-3">
          <BrandMark />
          <span className="font-display text-lg font-bold tracking-tight">Banking Simulator</span>
        </div>
        <div className="relative">
          <p className="max-w-md font-display text-4xl leading-[1.1] font-bold tracking-tight">
            Ogni euro è scritto due volte. Così non se ne perde nessuno.
          </p>
          <p className="mt-4 max-w-md text-base leading-relaxed text-white/70">
            Ogni bonifico è un addebito su un conto e un accredito su un altro, registrati insieme o per niente.
          </p>
          <figure className="mt-10 max-w-md rounded-card border border-white/10 bg-white/5 p-5 font-mono text-sm">
            <figcaption className="mb-3 font-sans text-xs font-medium tracking-wide text-white/50 uppercase">Esempio di una registrazione</figcaption>
            <div className="flex justify-between gap-4 text-white/80">
              <span>Addebito · conto di Alice</span>
              <span className="tabular-nums">−30,00 €</span>
            </div>
            <div className="mt-1.5 flex justify-between gap-4 text-white/80">
              <span>Accredito · conto di Bob</span>
              <span className="text-sage-400 tabular-nums">+30,00 €</span>
            </div>
            <div className="mt-3 flex justify-between gap-4 border-t border-white/10 pt-3 font-medium text-white">
              <span>Somma</span>
              <span className="tabular-nums">0,00 €</span>
            </div>
          </figure>
        </div>
        <p className="relative text-xs text-white/50">Simulatore bancario a scopo dimostrativo. Nessun denaro reale.</p>
      </aside>

      <main className="flex items-center justify-center px-4 py-10 sm:px-8">
        <div className="w-full max-w-sm">
          <div className="mb-8 flex items-center gap-3 lg:hidden">
            <BrandMark />
            <span className="font-display text-lg font-bold tracking-tight text-ink-900">Banking Simulator</span>
          </div>
          <h1 className="text-3xl font-bold text-ink-900">{mode === 'login' ? 'Accedi' : 'Crea un account'}</h1>
          <p className="mt-2 text-sm text-ink-500">
            {mode === 'login' ? 'Entra per vedere conti, movimenti e bonifici.' : 'Bastano nome, email e una password lunga.'}
          </p>

          <form className="mt-8 space-y-5" onSubmit={(event) => void submit(event)} noValidate>
            {notice === 'expired' && mode === 'login' && !failure && (
              <Alert tone="info" title="Sessione scaduta">
                Per sicurezza ti chiediamo di accedere di nuovo.
              </Alert>
            )}
            {notice === 'passwordChanged' && mode === 'login' && !failure && (
              <Alert tone="success" title="Password cambiata">
                Tutte le sessioni sono state chiuse. Accedi con la nuova password.
              </Alert>
            )}
            {mode === 'register' && (
              <Field label="Nome e cognome" error={errors.fullName}>
                <Input value={fullName} onChange={(event) => setFullName(event.target.value)} autoComplete="name" maxLength={120} />
              </Field>
            )}
            <Field label="Email" error={errors.email}>
              <Input type="email" value={email} onChange={(event) => setEmail(event.target.value)} autoComplete="email" inputMode="email" />
            </Field>
            <Field
              label="Password"
              error={errors.password}
              hint={mode === 'register' ? `Almeno ${MIN_PASSWORD} caratteri.` : undefined}
            >
              <Input
                type={showPassword ? 'text' : 'password'}
                value={password}
                onChange={(event) => setPassword(event.target.value)}
                autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
                trailing={
                  <button
                    type="button"
                    onClick={() => setShowPassword((value) => !value)}
                    aria-label={showPassword ? 'Nascondi la password' : 'Mostra la password'}
                    aria-pressed={showPassword}
                    className="flex size-9 items-center justify-center rounded-md hover:bg-mist hover:text-ink-900"
                  >
                    {showPassword ? <EyeOff className="size-4" aria-hidden /> : <Eye className="size-4" aria-hidden />}
                  </button>
                }
              />
            </Field>
            {failure && <Alert tone="error">{failure}</Alert>}
            <Button type="submit" size="lg" className="w-full" loading={busy}>
              {mode === 'login' ? 'Accedi' : 'Crea l’account'}
            </Button>
          </form>

          <p className="mt-6 text-center text-sm text-ink-500">
            {mode === 'login' ? 'Non hai un account?' : 'Hai già un account?'}{' '}
            <button
              type="button"
              className="font-semibold text-accent-600 hover:underline"
              onClick={() => {
                setMode(mode === 'login' ? 'register' : 'login');
                setErrors({});
                setFailure(null);
              }}
            >
              {mode === 'login' ? 'Registrati' : 'Accedi'}
            </button>
          </p>
          <p className="mt-8 rounded-control border border-dashed border-line-strong px-4 py-3 text-center text-xs leading-relaxed text-ink-500">
            Utente dimostrativo: <span className="font-mono text-ink-700">alice@bankingsim.demo</span>
            <br />
            password <span className="font-mono text-ink-700">demo-password-only</span>
          </p>
        </div>
      </main>
    </div>
  );
}
