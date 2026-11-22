import { Landmark, PiggyBank, type LucideIcon } from 'lucide-react';
import type { Account } from '../../shared/api/types';

// How an account is described to its owner.

export const STATUS: Record<Account['status'], { label: string; tone: 'success' | 'warning' | 'neutral' }> = {
  ACTIVE: { label: 'Attivo', tone: 'success' },
  FROZEN: { label: 'Bloccato', tone: 'warning' },
  CLOSED: { label: 'Chiuso', tone: 'neutral' },
};

export const PRODUCTS: Record<'CHECKING' | 'SAVINGS', { label: string; icon: LucideIcon }> = {
  CHECKING: { label: 'Conto corrente', icon: Landmark },
  SAVINGS: { label: 'Conto deposito', icon: PiggyBank },
};

export function productIcon(account: Account): LucideIcon {
  return account.product ? PRODUCTS[account.product].icon : Landmark;
}

export function productLabel(account: Account): string {
  return account.product ? PRODUCTS[account.product].label : 'Conto';
}

/** The kind of account, to show under its name; nothing when the name already says it. */
export function productCaption(account: Account): string | null {
  const label = productLabel(account);
  return label.toLowerCase() === account.displayName.trim().toLowerCase() ? null : label;
}
