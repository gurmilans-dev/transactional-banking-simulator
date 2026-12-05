import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { ApiClient } from '../../shared/api/client';
import type { TokenResponse, User } from '../../shared/api/types';

interface Auth {
  client: ApiClient;
  user: User | null;
  /** True while the page restores a session from the refresh cookie. */
  restoring: boolean;
  /** Why the person is back on the login page without having asked to sign out, if that is the case. */
  notice: SignedOutNotice | null;
  login: (email: string, password: string) => Promise<void>;
  register: (email: string, password: string, fullName: string) => Promise<void>;
  logout: () => Promise<void>;
  /** Replaces the profile after the person edited it. */
  setUser: (user: User) => void;
  /** After a password change every session is over on the server: ends this one here too, saying why. */
  endSession: (notice: SignedOutNotice) => Promise<void>;
}

export type SignedOutNotice = 'expired' | 'passwordChanged';

const AuthContext = createContext<Auth | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const client = useMemo(() => new ApiClient(), []);
  const [user, setUser] = useState<User | null>(null);
  const [restoring, setRestoring] = useState(true);
  const [notice, setNotice] = useState<SignedOutNotice | null>(null);

  // After a reload the access token (kept only in memory) is gone: the HttpOnly cookie renews it.
  useEffect(() => {
    let cancelled = false;
    void (async () => {
      try {
        if (await client.renew()) {
          const me = await client.request<User>('/api/v1/me');
          if (!cancelled) setUser(me.body);
        }
      } catch {
        // Server unreachable or session unusable: the login page, as without a cookie. Not an unhandled rejection.
      } finally {
        if (!cancelled) setRestoring(false);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [client]);

  // A request found the session gone (expired, revoked, or signed out elsewhere): back to the login.
  useEffect(() => {
    client.onSessionExpired = () => {
      setUser(null);
      setNotice('expired');
    };
    return () => {
      client.onSessionExpired = null;
    };
  }, [client]);

  const login = useCallback(
    async (email: string, password: string) => {
      const response = await client.request<TokenResponse>('/api/v1/auth/login', {
        method: 'POST',
        body: JSON.stringify({ email, password }),
      });
      client.setAccessToken(response.body.accessToken);
      setNotice(null);
      setUser(response.body.user);
    },
    [client],
  );

  const register = useCallback(
    async (email: string, password: string, fullName: string) => {
      await client.request('/api/v1/auth/register', {
        method: 'POST',
        body: JSON.stringify({ email, password, fullName }),
      });
      await login(email, password);
    },
    [client, login],
  );

  const logout = useCallback(async () => {
    try {
      await client.request('/api/v1/auth/logout', { method: 'POST' });
    } finally {
      client.setAccessToken(null);
      setNotice(null);
      setUser(null);
    }
  }, [client]);

  const endSession = useCallback(
    async (reason: SignedOutNotice) => {
      try {
        // Clears the refresh cookie; the session it named is already invalid on the server.
        await client.request('/api/v1/auth/logout', { method: 'POST' });
      } catch {
        // without the network the cookie stays, and is refused at the next renewal
      } finally {
        client.setAccessToken(null);
        setNotice(reason);
        setUser(null);
      }
    },
    [client],
  );

  const value = useMemo(
    () => ({ client, user, restoring, notice, login, register, logout, setUser, endSession }),
    [client, user, restoring, notice, login, register, logout, endSession],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): Auth {
  const auth = useContext(AuthContext);
  if (!auth) throw new Error('useAuth outside AuthProvider');
  return auth;
}
