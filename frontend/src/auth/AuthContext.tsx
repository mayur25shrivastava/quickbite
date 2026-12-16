import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { configureTokenStore, type TokenStore } from '../api/client';
import * as api from '../api/endpoints';
import type { TokenResponse, User } from '../api/types';

const STORAGE_KEY = 'quickbite.tokens';

/**
 * Tokens live in localStorage so a reload keeps the user signed in. Trade-off: any script on the page (XSS) can read
 * them; an httpOnly cookie would be safer but needs CSRF protection and changes the auth service (see the notes).
 */
function readStoredTokens(): TokenResponse | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? (JSON.parse(raw) as TokenResponse) : null;
  } catch {
    return null;
  }
}

interface AuthState {
  user: User | null;
  /** True while the stored tokens are being checked after a page load. */
  loading: boolean;
  signIn(email: string, password: string): Promise<void>;
  signUp(email: string, password: string): Promise<void>;
  signOut(): void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState<boolean>(() => readStoredTokens() !== null);

  // The API client reads and writes tokens through this store, so a silent refresh is saved too.
  const tokenStore = useMemo<TokenStore>(
    () => ({
      get: readStoredTokens,
      set: (tokens) => {
        try {
          if (tokens) {
            localStorage.setItem(STORAGE_KEY, JSON.stringify(tokens));
          } else {
            localStorage.removeItem(STORAGE_KEY);
            setUser(null); // the refresh token was rejected: the session is over
          }
        } catch {
          // storage blocked: the user simply has to sign in again after a reload
        }
      },
    }),
    [],
  );
  configureTokenStore(tokenStore);

  useEffect(() => {
    if (!readStoredTokens()) {
      return;
    }
    api
      .fetchMe()
      .then(setUser)
      .catch(() => tokenStore.set(null))
      .finally(() => setLoading(false));
  }, [tokenStore]);

  const signIn = useCallback(
    async (email: string, password: string) => {
      tokenStore.set(await api.login(email, password));
      setUser(await api.fetchMe());
    },
    [tokenStore],
  );

  const signUp = useCallback(
    async (email: string, password: string) => {
      await api.register(email, password);
      await signIn(email, password);
    },
    [signIn],
  );

  const signOut = useCallback(() => {
    tokenStore.set(null);
    setUser(null);
    queryClient.clear(); // nothing of the previous user may stay in the cache
  }, [tokenStore, queryClient]);

  const value = useMemo(() => ({ user, loading, signIn, signUp, signOut }), [user, loading, signIn, signUp, signOut]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const value = useContext(AuthContext);
  if (!value) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return value;
}
