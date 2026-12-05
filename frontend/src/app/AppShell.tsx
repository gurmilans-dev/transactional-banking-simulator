import { useQueryClient } from '@tanstack/react-query';
import { ChevronDown, LogOut, PanelLeftClose, PanelLeftOpen, UserRound } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router';
import { useAuth } from '../features/auth/AuthContext';
import { PendingOperationsPanel } from '../features/transfers/PendingOperationsPanel';
import { usePendingOperations } from '../features/transfers/usePendingOperations';
import { cn } from '../shared/ui';
import { BOTTOM_NAV, NAV, sectionOf } from './navigation';

/** Two ledger lines of different length: the debit and the credit of every entry. */
export function BrandMark({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 32 32" className={cn('size-8 shrink-0', className)} aria-hidden>
      <rect width="32" height="32" rx="9" className="fill-accent-600" />
      <rect x="8" y="10.5" width="16" height="3.5" rx="1.75" className="fill-white" />
      <rect x="8" y="18" width="10" height="3.5" rx="1.75" className="fill-champagne-500" />
    </svg>
  );
}

function initials(fullName: string): string {
  const words = fullName.trim().split(/\s+/).filter(Boolean);
  const first = words[0]?.[0] ?? '';
  const last = words.length > 1 ? (words.at(-1)?.[0] ?? '') : '';
  return (first + last).toUpperCase() || '?';
}

const COMPACT_NAV_KEY = 'bankingsim.nav.compact';

/**
 * Whether the desktop sidebar is reduced to its icons. A preference of this browser, so local
 * storage: a private window or blocked storage simply starts wide and forgets the choice on reload.
 */
function useCompactNav(): [boolean, () => void] {
  const [compact, setCompact] = useState(() => {
    try {
      return localStorage.getItem(COMPACT_NAV_KEY) === '1';
    } catch {
      return false;
    }
  });

  useEffect(() => {
    try {
      localStorage.setItem(COMPACT_NAV_KEY, compact ? '1' : '0');
    } catch {
      // Storage unavailable: the choice holds until the page is reloaded.
    }
  }, [compact]);

  return [compact, () => setCompact((value) => !value)];
}

/**
 * The frame of every signed-in page: a sidebar on a desktop, which the person can reduce to an icon
 * rail (the rail is the only form on a tablet), a bar of five sections within reach of the thumb on
 * a phone, and a header with the page title and the account menu.
 */
export function AppShell() {
  const [compact, toggleCompact] = useCompactNav();
  // The wide sidebar exists only from lg up; below, the rail (md) or the bottom bar.
  const wide = !compact;
  const { pathname } = useLocation();
  const section = sectionOf(pathname);
  const title = section?.label ?? 'Pagina non trovata';
  const heading = useRef<HTMLHeadingElement>(null);
  const shownPath = useRef(pathname);

  // A new page: title for the tab, top of the page, and focus on the heading so a screen reader
  // announces where the person has arrived. Not on the first page after loading: there the focus
  // stays at the start of the document, where the first Tab finds the link that skips the navigation.
  // Comparing paths, rather than counting renders, also holds when React runs an effect twice.
  useEffect(() => {
    document.title = `${title} · Banking Simulator`;
    if (shownPath.current === pathname) return;
    shownPath.current = pathname;
    window.scrollTo(0, 0);
    heading.current?.focus({ preventScroll: true });
  }, [title, pathname]);

  return (
    <div className={cn('min-h-dvh transition-[padding] duration-200 ease-out motion-reduce:transition-none md:pl-[4.75rem]', wide && 'lg:pl-64')}>
      <a
        href="#contenuto"
        className="sr-only z-50 rounded-control bg-navy-900 px-4 py-2 text-sm font-semibold text-white focus:not-sr-only focus:fixed focus:top-3 focus:left-3"
      >
        Vai al contenuto
      </a>

      {/* Navy: the structure of the application. White text 15.8:1 (11.7:1 on the active item), white/70
          8.4:1, white/55 5.7:1. The focus ring is champagne (7.3:1): forest green would not show on navy.
          Its width animates between rail and sidebar: overflow is clipped, and the texts do not wrap,
          so nothing spills over the page halfway through. */}
      <aside
        id="menu-laterale"
        className={cn(
          'fixed inset-y-0 left-0 z-30 hidden w-[4.75rem] flex-col overflow-hidden bg-navy-900 text-white transition-[width] duration-200 ease-out motion-reduce:transition-none md:flex',
          wide && 'lg:w-64',
        )}
      >
        <Link
          to="/"
          // Inset ring: the link fills the width of the sidebar, which clips anything outside it.
          className={cn('flex h-16 shrink-0 items-center gap-3 px-[1.375rem] focus-visible:-outline-offset-2 focus-visible:outline-champagne-500', wide && 'lg:px-6')}
          aria-label="Banking Simulator, dashboard"
        >
          <BrandMark />
          <span className={cn('hidden font-display text-lg font-bold tracking-tight whitespace-nowrap', wide && 'lg:block')}>Banking Simulator</span>
        </Link>
        <nav aria-label="Sezioni" className="flex-1 space-y-1 px-3 py-4">
          {NAV.map(({ path, label, icon: Icon }) => (
            <NavLink
              key={path}
              to={path}
              end={path === '/'}
              title={label}
              className={({ isActive }) =>
                cn(
                  'group relative flex h-11 items-center gap-3 rounded-control px-3.5 text-sm transition-colors',
                  'focus-visible:outline-champagne-500',
                  isActive ? 'bg-white/10 font-semibold text-white' : 'font-medium text-white/70 hover:bg-navy-800 hover:text-white',
                )
              }
            >
              {({ isActive }) => (
                <>
                  <span aria-hidden className={cn('absolute inset-y-2.5 -left-3 w-1 rounded-r-full bg-champagne-500', !isActive && 'hidden')} />
                  <Icon className="size-5 shrink-0" aria-hidden />
                  <span className={cn('sr-only whitespace-nowrap', wide && 'lg:not-sr-only')}>{label}</span>
                </>
              )}
            </NavLink>
          ))}
        </nav>
        {/* Desktop only: a tablet has room for the rail alone, so there is nothing to choose. */}
        <div className="hidden border-t border-white/10 p-3 lg:block">
          {wide && (
            // Laid out at its final width, so it does not reflow while the sidebar opens.
            <p className="min-w-58 px-3 pt-1 pb-3 text-xs leading-relaxed text-white/55">Simulatore bancario a scopo dimostrativo. Nessun denaro reale.</p>
          )}
          <button
            type="button"
            onClick={toggleCompact}
            aria-controls="menu-laterale"
            title={wide ? undefined : 'Espandi il menu'}
            className="flex h-11 w-full items-center gap-3 rounded-control px-3.5 text-sm font-medium text-white/70 transition-colors hover:bg-navy-800 hover:text-white focus-visible:outline-champagne-500"
          >
            {wide ? <PanelLeftClose className="size-5 shrink-0" aria-hidden /> : <PanelLeftOpen className="size-5 shrink-0" aria-hidden />}
            <span className={cn('whitespace-nowrap', !wide && 'sr-only')}>{wide ? 'Riduci il menu' : 'Espandi il menu'}</span>
          </button>
        </div>
      </aside>

      <header className="sticky top-0 z-20 border-b border-line bg-canvas/85 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between gap-4 px-4 sm:px-6 lg:px-8">
          <div className="flex min-w-0 items-center gap-3">
            <Link to="/" className="md:hidden" aria-label="Banking Simulator, dashboard">
              <BrandMark />
            </Link>
            <h1 ref={heading} tabIndex={-1} className="truncate text-xl font-bold text-ink-900 outline-none sm:text-2xl">
              {title}
            </h1>
          </div>
          <AccountMenu />
        </div>
      </header>

      <main id="contenuto" tabIndex={-1} className="mx-auto max-w-6xl space-y-6 px-4 py-6 pb-28 outline-none sm:px-6 md:pb-12 lg:px-8">
        {section?.path !== '/bonifici' && <PendingBanner />}
        <Outlet />
      </main>

      <nav
        aria-label="Sezioni"
        className="fixed inset-x-0 bottom-0 z-30 border-t border-line bg-surface/95 pb-[env(safe-area-inset-bottom)] backdrop-blur-md md:hidden"
      >
        <ul className="mx-auto grid max-w-md grid-cols-5">
          {BOTTOM_NAV.map(({ path, short, icon: Icon }) => (
            <li key={path}>
              <NavLink
                to={path}
                end={path === '/'}
                className={({ isActive }) =>
                  cn(
                    'flex h-16 flex-col items-center justify-center gap-1 text-[0.6875rem] transition-colors',
                    isActive ? 'font-bold text-accent-700' : 'font-medium text-ink-500',
                  )
                }
              >
                {({ isActive }) => (
                  <>
                    <span className={cn('flex h-7 w-12 items-center justify-center rounded-full transition-colors', isActive && 'bg-accent-100')}>
                      <Icon className="size-5" aria-hidden />
                    </span>
                    {short}
                  </>
                )}
              </NavLink>
            </li>
          ))}
        </ul>
      </nav>
    </div>
  );
}

/** Rule 5 of API §8.4: an operation found unresolved when a page loads is shown and checked, never repeated. */
function PendingBanner() {
  const pending = usePendingOperations();
  return <PendingOperationsPanel views={pending.views} onDismiss={pending.dismiss} />;
}

/** The signed-in person, with the way to their profile and out. Closes on Escape, on a click outside, on navigation. */
function AccountMenu() {
  const { user, logout } = useAuth();
  const queryClient = useQueryClient();
  const { pathname } = useLocation();
  const [open, setOpen] = useState(false);
  const container = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);

  useEffect(() => setOpen(false), [pathname]);

  useEffect(() => {
    if (!open) return;
    const onPointer = (event: PointerEvent) => {
      if (!container.current?.contains(event.target as Node)) setOpen(false);
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpen(false);
        trigger.current?.focus();
      }
    };
    document.addEventListener('pointerdown', onPointer);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', onPointer);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  if (!user) return null;

  return (
    <div ref={container} className="relative">
      <button
        ref={trigger}
        type="button"
        aria-expanded={open}
        aria-controls="menu-account"
        aria-label={`Menu account di ${user.fullName}`}
        onClick={() => setOpen((value) => !value)}
        className="flex h-11 items-center gap-2.5 rounded-full border border-line bg-surface py-1 pr-3 pl-1 text-sm font-semibold text-ink-900 transition-colors hover:border-line-strong"
      >
        <span className="flex size-9 items-center justify-center rounded-full bg-navy-900 text-xs font-bold tracking-wide text-white">
          {initials(user.fullName)}
        </span>
        <span className="hidden max-w-40 truncate sm:block">{user.fullName}</span>
        <ChevronDown className={cn('size-4 text-ink-500 transition-transform', open && 'rotate-180')} aria-hidden />
      </button>
      {open && (
        <div id="menu-account" className="absolute right-0 z-40 mt-2 w-64 animate-rise rounded-card border border-line bg-surface p-2 shadow-pop">
          <div className="border-b border-line px-3 pt-2 pb-3">
            <p className="truncate text-sm font-semibold text-ink-900">{user.fullName}</p>
            <p className="truncate text-xs text-ink-500">{user.email}</p>
          </div>
          <Link to="/profilo" className="mt-2 flex h-10 items-center gap-3 rounded-control px-3 text-sm font-medium text-ink-900 hover:bg-mist">
            <UserRound className="size-4 text-ink-500" aria-hidden />
            Profilo
          </Link>
          <button
            type="button"
            onClick={() => {
              queryClient.clear();
              void logout();
            }}
            className="flex h-10 w-full items-center gap-3 rounded-control px-3 text-sm font-medium text-ink-900 hover:bg-mist"
          >
            <LogOut className="size-4 text-ink-500" aria-hidden />
            Esci
          </button>
        </div>
      )}
    </div>
  );
}
