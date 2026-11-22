import { ApiError, NetworkError } from '../../shared/api/client';

export interface AnalyticsProblem {
  title: string;
  detail: string;
  /** Whether trying again can help: a refusal of access does not change by repeating it. */
  retry: boolean;
}

/**
 * What to tell the person when a report cannot be loaded. The cases are kept apart because they mean
 * different things: a route the server does not have (a server older than the analytics), a session
 * that ended, an access refused, a server error, no connection. An empty report is not a problem at
 * all: it is a successful answer and the page shows it as such.
 */
export function analyticsProblem(error: unknown): AnalyticsProblem {
  if (error instanceof NetworkError) {
    return { title: 'Connessione non riuscita', detail: 'Il server non ha risposto. Controlla la connessione e riprova.', retry: true };
  }
  if (error instanceof ApiError) {
    if (error.status === 404) {
      // RESOURCE_NOT_FOUND on these paths is a route the server does not expose, never someone
      // else's data: the reports only ever read the caller's own movements.
      return {
        title: 'Analisi non disponibili su questo server',
        detail: 'Il server non espone ancora le analisi e va aggiornato. Conti, movimenti e bonifici non sono coinvolti.',
        retry: true,
      };
    }
    if (error.status === 401) {
      return { title: 'Sessione scaduta', detail: error.message, retry: false };
    }
    if (error.status === 403) {
      return { title: 'Accesso non consentito', detail: error.message, retry: false };
    }
    if (error.status === 429 || error.status === 503) {
      return { title: 'Servizio occupato', detail: error.message, retry: true };
    }
    if (error.status >= 500) {
      return { title: 'Errore del server', detail: 'Non siamo riusciti a calcolare le analisi. Riprova tra poco.', retry: true };
    }
    return { title: 'Richiesta non accettata', detail: error.message, retry: false };
  }
  return { title: 'Errore imprevisto', detail: 'Non siamo riusciti a caricare le analisi.', retry: true };
}

/**
 * In development only, the technical side of a failed report for the console: status, code and
 * request identifier, which match the server's log line. Never a token, an account or an amount.
 */
export function describeForLog(error: unknown): Record<string, unknown> {
  if (error instanceof ApiError) return { status: error.status, code: error.code, requestId: error.requestId };
  if (error instanceof NetworkError) return { network: true };
  return { error: error instanceof Error ? error.name : typeof error };
}
