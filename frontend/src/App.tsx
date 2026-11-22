import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useEffect } from 'react';
import { BrowserRouter, Route, Routes } from 'react-router';
import { AppShell, BrandMark } from './app/AppShell';
import { NotFoundPage } from './app/NotFoundPage';
import { AccountsPage } from './features/accounts/AccountsPage';
import { AnalyticsPage } from './features/analytics/AnalyticsPage';
import { AuthProvider, useAuth } from './features/auth/AuthContext';
import { AuthPage } from './features/auth/AuthPage';
import { DashboardPage } from './features/dashboard/DashboardPage';
import { MovementsPage } from './features/movements/MovementsPage';
import { ProfilePage } from './features/profile/ProfilePage';
import { TransferPage } from './features/transfers/TransferPage';
import { Spinner, ToastProvider } from './shared/ui';

const queryClient = new QueryClient({
  defaultOptions: { queries: { retry: 1, refetchOnWindowFocus: false } },
});

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <ToastProvider>
          <BrowserRouter>
            <Gate />
          </BrowserRouter>
        </ToastProvider>
      </AuthProvider>
    </QueryClientProvider>
  );
}

/** Nothing of the application is rendered, and nothing is fetched, until someone is signed in. */
function Gate() {
  const { user, restoring } = useAuth();

  // Another person's data must never outlive their session in the cache.
  useEffect(() => {
    if (!user) queryClient.clear();
  }, [user]);

  if (restoring) {
    return (
      <div className="flex min-h-dvh flex-col items-center justify-center gap-4">
        <BrandMark className="size-10" />
        <Spinner label="Ripristino della sessione…" />
      </div>
    );
  }
  if (!user) {
    return <AuthPage />;
  }
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<DashboardPage />} />
        <Route path="conti" element={<AccountsPage />} />
        <Route path="movimenti" element={<MovementsPage />} />
        <Route path="bonifici" element={<TransferPage />} />
        <Route path="analisi" element={<AnalyticsPage />} />
        <Route path="profilo" element={<ProfilePage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
