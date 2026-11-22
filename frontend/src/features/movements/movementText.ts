import { ArrowDownLeft, ArrowUpRight, type LucideIcon } from 'lucide-react';
import type { Movement } from '../../shared/api/types';
import { categoryOf } from '../../shared/categories';

// How a movement is described to its owner, in one place for the dashboard and the statement.

const TYPE_LABELS: Record<Movement['type'], (movement: Movement) => string> = {
  TRANSFER: (movement) => (movement.direction === 'DEBIT' ? 'Bonifico inviato' : 'Bonifico ricevuto'),
  DEPOSIT: () => 'Versamento',
  WITHDRAWAL: () => 'Prelievo',
  REVERSAL: () => 'Storno',
};

/** The description written by whoever ordered the transfer, or what kind of movement it is. */
export function movementTitle(movement: Movement): string {
  return movement.description ?? TYPE_LABELS[movement.type](movement);
}

/** "A Bob B." or "Da Alice R."; nothing for deposits and withdrawals, whose other side is the bank. */
export function movementCounterparty(movement: Movement): string | null {
  if (movement.type === 'DEPOSIT' || movement.type === 'WITHDRAWAL') return null;
  return `${movement.direction === 'DEBIT' ? 'A' : 'Da'} ${movement.counterparty.displayName}`;
}

export function movementIcon(movement: Movement): LucideIcon {
  return categoryOf(movement.category)?.icon ?? (movement.direction === 'DEBIT' ? ArrowUpRight : ArrowDownLeft);
}
