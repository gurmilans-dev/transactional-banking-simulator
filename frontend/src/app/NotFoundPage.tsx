import { CircleQuestionMark } from 'lucide-react';
import { ButtonLink, Card, EmptyState } from '../shared/ui';

export function NotFoundPage() {
  return (
    <Card className="mx-auto max-w-2xl">
      <EmptyState icon={CircleQuestionMark} title="Questa pagina non esiste" action={<ButtonLink to="/">Torna alla dashboard</ButtonLink>}>
        L’indirizzo potrebbe essere stato scritto male, oppure la pagina è stata spostata.
      </EmptyState>
    </Card>
  );
}
