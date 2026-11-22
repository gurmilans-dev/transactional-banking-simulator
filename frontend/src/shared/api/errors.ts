// Messages for the user, in Italian, from the stable error code (API §7): the client never relies
// on the English diagnostic text of title or detail.

const MESSAGES: Record<string, string> = {
  VALIDATION_FAILED: 'Alcuni campi non sono validi.',
  MALFORMED_REQUEST: 'La richiesta non è valida.',
  UNAUTHENTICATED: 'La sessione è scaduta: accedi di nuovo.',
  INVALID_CREDENTIALS: 'Email o password non corrette.',
  REFRESH_TOKEN_INVALID: 'La sessione è scaduta: accedi di nuovo.',
  REFRESH_TOKEN_ROTATED: 'La sessione è stata rinnovata in un’altra scheda: accedi di nuovo.',
  LOGIN_TEMPORARILY_LOCKED: 'Troppi tentativi non riusciti: l’accesso è sospeso per 15 minuti.',
  ACCESS_TOKEN_OUTDATED: 'Le tue credenziali o i tuoi permessi sono cambiati: accedi di nuovo.',
  ACCESS_DENIED: 'Non hai i permessi per questa operazione.',
  CURRENT_PASSWORD_INCORRECT: 'La password attuale non è corretta.',
  RESOURCE_NOT_FOUND: 'Risorsa non trovata.',
  EMAIL_ALREADY_REGISTERED: 'Esiste già un utente con questa email.',
  IDEMPOTENCY_IN_PROGRESS: "L'operazione è ancora in elaborazione.",
  IDEMPOTENCY_KEY_REUSED: "L'operazione non corrisponde a quella già inviata.",
  SOURCE_ACCOUNT_NOT_FOUND: 'Il conto di addebito non esiste o non è tuo.',
  DESTINATION_ACCOUNT_NOT_FOUND: 'Nessun conto ha questo numero.',
  DESTINATION_ACCOUNT_UNAVAILABLE: 'Il conto beneficiario non può ricevere bonifici.',
  ACCOUNT_NOT_ACTIVE: 'Il conto di addebito è bloccato o chiuso.',
  SAME_ACCOUNT_TRANSFER: 'Il conto di addebito e il beneficiario coincidono.',
  CURRENCY_MISMATCH: 'La valuta non corrisponde a quella dei conti.',
  UNSUPPORTED_CURRENCY: 'Valuta non supportata.',
  INSUFFICIENT_FUNDS: 'Saldo insufficiente.',
  AMOUNT_LIMIT_EXCEEDED: "L'importo supera il massimo per singola operazione.",
  ACCOUNT_LIMIT_REACHED: 'Hai già il numero massimo di conti (5).',
  RATE_LIMITED: 'Troppe richieste: riprova tra poco.',
  ACCOUNT_BUSY: 'Il conto è occupato da altre operazioni: riprova tra poco.',
  SERVICE_UNAVAILABLE: 'Servizio momentaneamente non disponibile: riprova tra poco.',
  INTERNAL_ERROR: 'Si è verificato un errore imprevisto.',
};

/** An unknown code falls back to the generic message of its HTTP class (API §7.1). */
export function messageFor(code: string | undefined, status: number): string {
  if (code && MESSAGES[code]) {
    return MESSAGES[code];
  }
  if (status >= 500) {
    return 'Si è verificato un errore imprevisto.';
  }
  return 'La richiesta non è stata accettata.';
}
