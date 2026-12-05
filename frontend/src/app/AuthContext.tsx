import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { configureApiAuth } from '../services/apiClient';
import { authApi } from '../services/vyaparApi';
import type {
  AuthResponse,
  LoginRequest,
  RegisterStoreRequest,
  StoreResponse,
} from '../types/api';

export const AUTH_SESSION_STORAGE_KEY = 'vyaparvoice.store_session';

export interface AuthSessionSnapshot {
  accessToken: string | null;
  store: StoreResponse | null;
  expiresAt: string | null;
}

interface PersistedAuthSession {
  accessToken: string;
  expiresAt: string | null;
  storeId: string | null;
}

interface AuthContextValue extends AuthSessionSnapshot {
  initializing: boolean;
  isAuthenticated: boolean;
  sessionExpiredMessage: string | null;
  login: (request: LoginRequest) => Promise<StoreResponse>;
  register: (request: RegisterStoreRequest) => Promise<StoreResponse>;
  logout: () => Promise<void>;
  refreshMe: () => Promise<StoreResponse | null>;
  setAuthenticatedStore: (store: StoreResponse) => void;
  clearSessionExpiredMessage: () => void;
}

const EMPTY_SESSION: AuthSessionSnapshot = {
  accessToken: null,
  store: null,
  expiresAt: null,
};

const AuthContext = createContext<AuthContextValue | null>(null);

export function resolveSafeAuthRedirect(state: unknown): string {
  const raw = (state as { from?: unknown } | null)?.from;
  if (typeof raw !== 'string') {
    return '/';
  }
  const trimmed = raw.trim();
  if (
    !trimmed.startsWith('/') ||
    trimmed.startsWith('//') ||
    trimmed.startsWith('/\\') ||
    trimmed.startsWith('/login') ||
    trimmed.startsWith('/register')
  ) {
    return '/';
  }
  return trimmed;
}

function getSessionStorageSafe(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.sessionStorage ?? null : null;
  } catch {
    return null;
  }
}

function parseJwtMetadata(token: string): { storeId: string | null; expiresAt: string | null } {
  try {
    const parts = token.split('.');
    if (parts.length !== 3) {
      return { storeId: null, expiresAt: null };
    }
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64.padEnd(base64.length + ((4 - (base64.length % 4)) % 4), '=');
    const decoded = JSON.parse(atob(padded)) as { sub?: unknown; exp?: unknown };
    const storeId = typeof decoded.sub === 'string' && decoded.sub.trim() ? decoded.sub.trim() : null;
    const expiresAt =
      typeof decoded.exp === 'number' && Number.isFinite(decoded.exp)
        ? new Date(decoded.exp * 1000).toISOString()
        : null;
    return { storeId, expiresAt };
  } catch {
    return { storeId: null, expiresAt: null };
  }
}

function isExpiredTimestamp(expiresAt: string | null): boolean {
  if (!expiresAt) {
    return false;
  }
  const expiryMs = Date.parse(expiresAt);
  if (!Number.isFinite(expiryMs)) {
    return true;
  }
  return expiryMs <= Date.now();
}

function clearStoredSession(): void {
  const storage = getSessionStorageSafe();
  if (!storage) {
    return;
  }
  try {
    storage.removeItem(AUTH_SESSION_STORAGE_KEY);
  } catch {
    // Ignore storage removal errors
  }
}

function writeStoredSession(persisted: PersistedAuthSession): void {
  const storage = getSessionStorageSafe();
  if (!storage) {
    return;
  }
  try {
    storage.setItem(AUTH_SESSION_STORAGE_KEY, JSON.stringify(persisted));
  } catch {
    // Ignore quota/private-mode storage write failures; memory session remains active
  }
}

function readValidStoredSession(): PersistedAuthSession | null {
  const storage = getSessionStorageSafe();
  if (!storage) {
    return null;
  }
  try {
    const raw = storage.getItem(AUTH_SESSION_STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed = JSON.parse(raw) as Partial<PersistedAuthSession> | null;
    const accessToken = typeof parsed?.accessToken === 'string' ? parsed.accessToken.trim() : '';
    if (!accessToken) {
      clearStoredSession();
      return null;
    }
    const jwtMeta = parseJwtMetadata(accessToken);
    const expiresAt =
      typeof parsed?.expiresAt === 'string' && parsed.expiresAt.trim()
        ? parsed.expiresAt.trim()
        : jwtMeta.expiresAt;
    if (isExpiredTimestamp(expiresAt)) {
      clearStoredSession();
      return null;
    }
    const storeId =
      typeof parsed?.storeId === 'string' && parsed.storeId.trim()
        ? parsed.storeId.trim()
        : jwtMeta.storeId;
    return { accessToken, expiresAt, storeId };
  } catch {
    clearStoredSession();
    return null;
  }
}

export interface AuthProviderProps {
  children: ReactNode;
  initialAuth?: {
    accessToken: string;
    store: StoreResponse;
    expiresAt?: string;
  } | null;
}

export function AuthProvider({ children, initialAuth = null }: AuthProviderProps) {
  const initialSnapshot: AuthSessionSnapshot = initialAuth
    ? {
        accessToken: initialAuth.accessToken,
        store: initialAuth.store,
        expiresAt: initialAuth.expiresAt ?? null,
      }
    : EMPTY_SESSION;

  const hasInitialStoredSession = !initialAuth && readValidStoredSession() !== null;

  const [session, setSession] = useState<AuthSessionSnapshot>(initialSnapshot);
  const [initializing, setInitializing] = useState<boolean>(hasInitialStoredSession);
  const [sessionExpiredMessage, setSessionExpiredMessage] = useState<string | null>(null);
  const sessionRef = useRef<AuthSessionSnapshot>(initialSnapshot);
  const authEpochRef = useRef<number>(0);
  const loggingOutRef = useRef<boolean>(false);

  const commitSession = useCallback((next: AuthSessionSnapshot) => {
    sessionRef.current = next;
    setSession(next);
  }, []);

  const handleUnauthorized = useCallback(() => {
    if (loggingOutRef.current || !sessionRef.current.accessToken) {
      return;
    }
    authEpochRef.current += 1;
    clearStoredSession();
    sessionRef.current = EMPTY_SESSION;
    setSession(EMPTY_SESSION);
    setSessionExpiredMessage('Your store session expired or is no longer valid. Please sign in again.');
  }, []);

  // Configure synchronous API auth binding immediately so child effects read current credentials
  configureApiAuth({
    getAuthState: () => ({
      accessToken: sessionRef.current.accessToken,
      storeId: sessionRef.current.store?.id ?? null,
    }),
    onUnauthorized: handleUnauthorized,
  });

  useEffect(() => {
    if (initialAuth) {
      setInitializing(false);
      return;
    }

    const stored = readValidStoredSession();
    if (!stored) {
      setInitializing(false);
      return;
    }

    let cancelled = false;
    const restoreEpoch = authEpochRef.current;

    void (async () => {
      try {
        const verifiedStore = await authApi.me({
          accessToken: stored.accessToken,
          storeId: stored.storeId,
        });
        if (cancelled || restoreEpoch !== authEpochRef.current) {
          return;
        }
        writeStoredSession({
          accessToken: stored.accessToken,
          expiresAt: stored.expiresAt,
          storeId: verifiedStore.id,
        });
        setSessionExpiredMessage(null);
        commitSession({
          accessToken: stored.accessToken,
          store: verifiedStore,
          expiresAt: stored.expiresAt,
        });
      } catch {
        if (cancelled || restoreEpoch !== authEpochRef.current) {
          return;
        }
        clearStoredSession();
        commitSession(EMPTY_SESSION);
      } finally {
        if (!cancelled) {
          setInitializing(false);
        }
      }
    })();

    return () => {
      cancelled = true;
    };
  }, [commitSession, initialAuth]);

  useEffect(() => {
    if (!session.expiresAt || !session.accessToken) {
      return;
    }
    const expiryMs = new Date(session.expiresAt).getTime() - Date.now();
    if (!Number.isFinite(expiryMs)) {
      return;
    }
    if (expiryMs <= 0) {
      handleUnauthorized();
      return;
    }
    const timer = window.setTimeout(() => {
      handleUnauthorized();
    }, expiryMs);
    return () => window.clearTimeout(timer);
  }, [handleUnauthorized, session.accessToken, session.expiresAt]);

  const applyAuthResponse = useCallback(
    (res: AuthResponse): StoreResponse => {
      authEpochRef.current += 1;
      setSessionExpiredMessage(null);
      setInitializing(false);
      writeStoredSession({
        accessToken: res.accessToken,
        expiresAt: res.expiresAt,
        storeId: res.store.id,
      });
      commitSession({
        accessToken: res.accessToken,
        store: res.store,
        expiresAt: res.expiresAt,
      });
      return res.store;
    },
    [commitSession],
  );

  const login = useCallback(
    async (request: LoginRequest): Promise<StoreResponse> => {
      const res = await authApi.login(request);
      return applyAuthResponse(res);
    },
    [applyAuthResponse],
  );

  const register = useCallback(
    async (request: RegisterStoreRequest): Promise<StoreResponse> => {
      const res = await authApi.register(request);
      return applyAuthResponse(res);
    },
    [applyAuthResponse],
  );

  const logout = useCallback(async () => {
    authEpochRef.current += 1;
    loggingOutRef.current = true;
    const token = sessionRef.current.accessToken;
    const storeId = sessionRef.current.store?.id ?? null;

    clearStoredSession();
    setSessionExpiredMessage(null);
    setInitializing(false);
    commitSession(EMPTY_SESSION);

    try {
      if (token) {
        await authApi.logout({ accessToken: token, storeId });
      }
    } catch {
      // Clear client session even if backend session is already expired/unreachable
    } finally {
      loggingOutRef.current = false;
    }
  }, [commitSession]);

  const refreshMe = useCallback(async (): Promise<StoreResponse | null> => {
    if (!sessionRef.current.accessToken) {
      return null;
    }
    const freshStore = await authApi.me({
      accessToken: sessionRef.current.accessToken,
      storeId: sessionRef.current.store?.id ?? null,
    });
    commitSession({
      accessToken: sessionRef.current.accessToken,
      store: freshStore,
      expiresAt: sessionRef.current.expiresAt,
    });
    return freshStore;
  }, [commitSession]);

  const setAuthenticatedStore = useCallback(
    (store: StoreResponse) => {
      if (!sessionRef.current.accessToken) {
        return;
      }
      commitSession({
        accessToken: sessionRef.current.accessToken,
        store,
        expiresAt: sessionRef.current.expiresAt,
      });
    },
    [commitSession],
  );

  const clearSessionExpiredMessage = useCallback(() => {
    setSessionExpiredMessage(null);
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      ...session,
      initializing,
      isAuthenticated: Boolean(session.accessToken && session.store),
      sessionExpiredMessage,
      login,
      register,
      logout,
      refreshMe,
      setAuthenticatedStore,
      clearSessionExpiredMessage,
    }),
    [
      clearSessionExpiredMessage,
      initializing,
      login,
      logout,
      refreshMe,
      register,
      session,
      sessionExpiredMessage,
      setAuthenticatedStore,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
