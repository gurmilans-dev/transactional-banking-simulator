import { formatDateTime } from '../../shared/time/rome';
import { Alert, Amount, Button, type Tone } from '../../shared/ui';
import type { PendingView } from './usePendingOperations';

export const PENDING_LABELS: Record<PendingView['state'], string> = {
  unchecked: 'Esito da verificare',
  checking: 'Verifica in corso',
  processing: 'In elaborazione',
  unavailable: 'Verifica non disponibile: riproveremo a breve',
  executed: 'Eseguito',
  notExecuted: 'Non eseguito: puoi disporre di nuovo il bonifico',
  expired: 'Non più verificabile: controlla l’estratto conto',
};

const TONES: Partial<Record<PendingView['state'], Tone>> = { executed: 'success', notExecuted: 'info' };

/** Shows each operation with an uncertain outcome; never shows it as "failed" while it is open. */
export function PendingOperationsPanel({ views, onDismiss }: { views: PendingView[]; onDismiss: (key: string) => void }) {
  if (views.length === 0) return null;
  return (
    <div className="space-y-2">
      {views.map((view) => (
        <Alert
          key={view.record.key}
          tone={TONES[view.state] ?? 'warning'}
          title={`Bonifico del ${formatDateTime(new Date(view.record.createdAt).toISOString())}`}
          action={
            ['executed', 'notExecuted', 'expired'].includes(view.state) ? (
              <Button variant="ghost" size="sm" onClick={() => onDismiss(view.record.key)}>
                OK
              </Button>
            ) : undefined
          }
        >
          <strong>{PENDING_LABELS[view.state]}</strong>
          {view.transfer && (
            <>
              {' '}
              · <Amount money={view.transfer.amount} /> a {view.transfer.destination.displayName}
            </>
          )}
        </Alert>
      ))}
    </div>
  );
}
