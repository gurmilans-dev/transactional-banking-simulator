import { ArrowLeftRight, ChartPie, LayoutDashboard, ReceiptText, UserRound, Wallet, type LucideIcon } from 'lucide-react';

export interface NavItem {
  path: string;
  label: string;
  /** A shorter label for the bottom bar of a phone. */
  short: string;
  icon: LucideIcon;
}

/** The sections of the application, in the order of the sidebar. */
export const NAV: NavItem[] = [
  { path: '/', label: 'Dashboard', short: 'Home', icon: LayoutDashboard },
  { path: '/conti', label: 'Conti', short: 'Conti', icon: Wallet },
  { path: '/movimenti', label: 'Movimenti', short: 'Movimenti', icon: ReceiptText },
  { path: '/bonifici', label: 'Bonifici', short: 'Bonifico', icon: ArrowLeftRight },
  { path: '/analisi', label: 'Analisi delle spese', short: 'Analisi', icon: ChartPie },
  { path: '/profilo', label: 'Profilo', short: 'Profilo', icon: UserRound },
];

/** The bottom bar holds five sections; the profile is reached from the account menu in the header. */
export const BOTTOM_NAV = ['/', '/conti', '/bonifici', '/movimenti', '/analisi'].map(
  (path) => NAV.find((item) => item.path === path)!,
);

export function sectionOf(pathname: string): NavItem | undefined {
  return NAV.find((item) => (item.path === '/' ? pathname === '/' : pathname === item.path || pathname.startsWith(`${item.path}/`)));
}
