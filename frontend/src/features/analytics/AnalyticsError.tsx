import { RotateCw } from 'lucide-react';
import { useEffect } from 'react';
import { Alert, Button } from '../../shared/ui';
import { analyticsProblem, describeForLog } from './problems';

/**
 * A report that could not be loaded: what happened in words, and "Riprova" when trying again can help.
 * The technical details go to the console in development only.
 */
export function AnalyticsError({ error, onRetry, retrying = false }: { error: unknown; onRetry: () => void; retrying?: boolean }) {
  const problem = analyticsProblem(error);

  useEffect(() => {
    if (import.meta.env.DEV) console.warn('[analytics] report not loaded', describeForLog(error));
  }, [error]);

  return (
    <Alert
      tone="error"
      title={problem.title}
      action={
        problem.retry ? (
          <Button variant="secondary" size="sm" icon={RotateCw} loading={retrying} onClick={onRetry}>
            Riprova
          </Button>
        ) : undefined
      }
    >
      {problem.detail}
    </Alert>
  );
}
