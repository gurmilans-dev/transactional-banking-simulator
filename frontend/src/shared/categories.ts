import {
  ArrowLeftRight,
  Banknote,
  Bus,
  Ellipsis,
  HeartPulse,
  House,
  ShoppingBag,
  ShoppingBasket,
  Ticket,
  Utensils,
  Zap,
  type LucideIcon,
} from 'lucide-react';

// The transfer categories of the API (§10.3), as a customer reads them.

export interface Category {
  code: string;
  label: string;
  icon: LucideIcon;
}

export const CATEGORIES: Category[] = [
  { code: 'GROCERIES', label: 'Spesa alimentare', icon: ShoppingBasket },
  { code: 'DINING', label: 'Ristoranti e bar', icon: Utensils },
  { code: 'HOUSING', label: 'Casa e affitto', icon: House },
  { code: 'UTILITIES', label: 'Bollette', icon: Zap },
  { code: 'TRANSPORT', label: 'Trasporti', icon: Bus },
  { code: 'HEALTH', label: 'Salute', icon: HeartPulse },
  { code: 'LEISURE', label: 'Tempo libero', icon: Ticket },
  { code: 'SHOPPING', label: 'Acquisti', icon: ShoppingBag },
  { code: 'SALARY', label: 'Stipendio', icon: Banknote },
  { code: 'TRANSFER', label: 'Trasferimenti', icon: ArrowLeftRight },
  { code: 'OTHER', label: 'Altro', icon: Ellipsis },
];

const BY_CODE = new Map(CATEGORIES.map((category) => [category.code, category]));

/** An unknown code (a category added by a newer backend) is shown as it is, never hidden. */
export function categoryOf(code: string | null | undefined): Category | null {
  if (!code) return null;
  return BY_CODE.get(code) ?? { code, label: code, icon: Ellipsis };
}
