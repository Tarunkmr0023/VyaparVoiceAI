import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';
import { useAuth } from './AuthContext';
import { approvalApi, storeApi } from '../services/vyaparApi';
import { getErrorMessage } from '../services/apiClient';
import type { StoreResponse } from '../types/api';

interface StoreContextValue {
  store: StoreResponse | null;
  pendingApprovalsCount: number;
  loading: boolean;
  error: string | null;
  refreshStore: () => Promise<void>;
  refreshPendingApprovals: () => Promise<void>;
  setStore: (store: StoreResponse) => void;
}

const StoreContext = createContext<StoreContextValue | undefined>(undefined);

export function StoreProvider({ children }: { children: ReactNode }) {
  const { isAuthenticated, store: authStore, setAuthenticatedStore } = useAuth();
  const authStoreId = authStore?.id ?? null;

  const [store, setStoreState] = useState<StoreResponse | null>(authStore);
  const [pendingApprovalsCount, setPendingApprovalsCount] = useState<number>(0);
  const [loading, setLoading] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);

  const setStore = useCallback(
    (nextStore: StoreResponse) => {
      setStoreState(nextStore);
      setAuthenticatedStore(nextStore);
    },
    [setAuthenticatedStore],
  );

  const refreshPendingApprovals = useCallback(async () => {
    if (!isAuthenticated) {
      setPendingApprovalsCount(0);
      return;
    }
    try {
      const pending = await approvalApi.list('PENDING');
      setPendingApprovalsCount(pending.length);
    } catch {
      // Keep previous count if secondary badge fetch fails
    }
  }, [isAuthenticated]);

  const refreshStore = useCallback(async () => {
    if (!isAuthenticated || !authStoreId) {
      setStoreState(null);
      setPendingApprovalsCount(0);
      setError(null);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const [currentStore, pending] = await Promise.all([
        storeApi.getCurrent(),
        approvalApi.list('PENDING').catch(() => []),
      ]);
      setStoreState(currentStore);
      setAuthenticatedStore(currentStore);
      setPendingApprovalsCount(pending.length);
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [authStoreId, isAuthenticated, setAuthenticatedStore]);

  useEffect(() => {
    if (!isAuthenticated) {
      setStoreState(null);
      setPendingApprovalsCount(0);
      setError(null);
      setLoading(false);
      return;
    }
    void refreshStore();
  }, [isAuthenticated, refreshStore]);

  return (
    <StoreContext.Provider
      value={{
        store,
        pendingApprovalsCount,
        loading,
        error,
        refreshStore,
        refreshPendingApprovals,
        setStore,
      }}
    >
      {children}
    </StoreContext.Provider>
  );
}

export function useStore(): StoreContextValue {
  const ctx = useContext(StoreContext);
  if (!ctx) {
    throw new Error('useStore must be used inside StoreProvider');
  }
  return ctx;
}
