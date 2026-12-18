import { StrictMode } from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AUTH_SESSION_STORAGE_KEY, AuthProvider } from '../app/AuthContext';
import { AppRoutes } from '../app/App';
import { StoreProvider } from '../app/StoreContext';

const TEST_STORE = {
  id: '22222222-2222-2222-2222-222222222222',
  name: 'Lakshmi Kirana Store',
  ownerName: 'Anita Sharma',
  loginEmail: 'anita@lakshmi.in',
  preferredLanguage: 'hinglish',
  poApprovalLimitInr: 10000,
  defaultCreditLimitInr: 3500,
  poConfirmationPolicy: 'CONFIRM_WITHIN_LIMIT',
  createdAt: '2026-12-04T10:00:00Z',
  updatedAt: '2026-12-04T10:00:00Z',
};

function jsonResponse(body: unknown, status = 200) {
  return Promise.resolve(
    new Response(JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json', 'X-Correlation-Id': 'auth-test-corr' },
    })
  );
}

function renderUnauthed(initialRoute: string) {
  return render(
    <AuthProvider>
      <StoreProvider>
        <MemoryRouter initialEntries={[initialRoute]}>
          <AppRoutes />
        </MemoryRouter>
      </StoreProvider>
    </AuthProvider>
  );
}

function renderAuthed(initialRoute: string, token = 'jwt-store-token-abc') {
  return render(
    <AuthProvider initialAuth={{ accessToken: token, store: TEST_STORE }}>
      <StoreProvider>
        <MemoryRouter initialEntries={[initialRoute]}>
          <AppRoutes />
        </MemoryRouter>
      </StoreProvider>
    </AuthProvider>
  );
}

describe('Store Registration, Login & Protected Route Authentication', () => {
  beforeEach(() => {
    window.localStorage?.clear?.();
    window.sessionStorage?.clear?.();
    vi.restoreAllMocks();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    window.localStorage?.clear?.();
    window.sessionStorage?.clear?.();
  });

  it('redirects unauthenticated routes to /login without calling protected store APIs', async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    renderUnauthed('/sales');

    expect(await screen.findByRole('heading', { name: /Store Login/i })).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('validates login inputs, displays 401 errors, and attaches Bearer + X-Store-Id headers without localStorage', async () => {
    let loginAttempts = 0;
    const seenHeaders: Array<{ url: string; auth?: string; storeId?: string }> = [];

    const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const headersObj = (init?.headers ?? {}) as Record<string, string>;
      seenHeaders.push({
        url,
        auth: headersObj.Authorization,
        storeId: headersObj['X-Store-Id'],
      });

      if (url.includes('/api/v1/auth/login')) {
        loginAttempts += 1;
        if (loginAttempts === 1) {
          return jsonResponse({ errorCode: 'INVALID_CREDENTIALS', message: 'Invalid email or password' }, 401);
        }
        return jsonResponse({
          accessToken: 'jwt-lakshmi-999',
          tokenType: 'Bearer',
          expiresInSeconds: 28800,
          expiresAt: new Date(Date.now() + 8 * 3600 * 1000).toISOString(),
          store: TEST_STORE,
        });
      }
      if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
      if (url.includes('/api/v1/approvals')) return jsonResponse([]);
      if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
      if (url.includes('/api/v1/sales/summary')) {
        return jsonResponse({
          completedSalesCount: 0,
          completedSalesTotalInr: 0,
          cashCompletedTotalInr: 0,
          upiCompletedTotalInr: 0,
          udhaarCompletedTotalInr: 0,
          udhaarPaymentsCollectedInr: 0,
          moneyCollectedTotalInr: 0,
          outstandingUdhaarTotalInr: 0,
          cancelledSalesCount: 0,
          cancelledSalesTotalInr: 0,
        });
      }
      if (url.includes('/api/v1/activity/ai-telemetry')) {
        return jsonResponse({
          totalAiActions: 0,
          failedAiActions: 0,
          avgFirstAudioLatencyMs: 0,
          totalTokens: 0,
          totalEstimatedCostInr: 0,
          exactCostActions: 0,
          rangeCostActions: 0,
          unavailableCostActions: 0,
          totalEstimatedCostMinInr: 0,
          totalEstimatedCostMaxInr: 0,
          recentSessions: [],
        });
      }
      if (url.includes('/api/v1/activity')) return jsonResponse({ content: [] });
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderUnauthed('/login');

    // Empty submit triggers client validation
    await user.click(screen.getByRole('button', { name: /Sign In to Store/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/registered store email/i);

    await user.type(screen.getByLabelText(/Store login email/i), 'anita@lakshmi.in');
    await user.type(screen.getByLabelText(/^Password$/i), 'WrongPassword');
    await user.click(screen.getByRole('button', { name: /Sign In to Store/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/Invalid email or password/i);

    await user.clear(screen.getByLabelText(/^Password$/i));
    await user.type(screen.getByLabelText(/^Password$/i), 'StrongPass#1');
    await user.click(screen.getByRole('button', { name: /Sign In to Store/i }));

    expect((await screen.findAllByText('Lakshmi Kirana Store')).length).toBeGreaterThan(0);
    expect(window.localStorage?.length ?? 0).toBe(0);

    const storeCalls = seenHeaders.filter((c) => c.url.includes('/api/v1/stores/current'));
    expect(storeCalls.length).toBeGreaterThan(0);
    expect(storeCalls[0].auth).toBe('Bearer jwt-lakshmi-999');
    expect(storeCalls[0].storeId).toBe(TEST_STORE.id);
  });

  it('validates registration form and navigates to dashboard upon store creation', async () => {
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/auth/register')) {
        return jsonResponse(
          {
            accessToken: 'jwt-new-store-1',
            tokenType: 'Bearer',
            expiresInSeconds: 28800,
            expiresAt: new Date(Date.now() + 8 * 3600 * 1000).toISOString(),
            store: TEST_STORE,
          },
          201
        );
      }
      if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
      if (url.includes('/api/v1/approvals')) return jsonResponse([]);
      if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
      if (url.includes('/api/v1/sales/summary')) {
        return jsonResponse({
          completedSalesCount: 0,
          completedSalesTotalInr: 0,
          cashCompletedTotalInr: 0,
          upiCompletedTotalInr: 0,
          udhaarCompletedTotalInr: 0,
          udhaarPaymentsCollectedInr: 0,
          moneyCollectedTotalInr: 0,
          outstandingUdhaarTotalInr: 0,
          cancelledSalesCount: 0,
          cancelledSalesTotalInr: 0,
        });
      }
      if (url.includes('/api/v1/activity/ai-telemetry')) {
        return jsonResponse({
          totalAiActions: 0,
          failedAiActions: 0,
          avgFirstAudioLatencyMs: 0,
          totalTokens: 0,
          totalEstimatedCostInr: 0,
          exactCostActions: 0,
          rangeCostActions: 0,
          unavailableCostActions: 0,
          totalEstimatedCostMinInr: 0,
          totalEstimatedCostMaxInr: 0,
          recentSessions: [],
        });
      }
      if (url.includes('/api/v1/activity')) return jsonResponse({ content: [] });
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderUnauthed('/register');

    const signInLink = screen.getByRole('link', { name: /Already registered\? Sign in to your store/i });
    expect(signInLink).toHaveAttribute('href', '/login');

    await user.type(screen.getByLabelText(/Store name/i), 'Lakshmi Kirana Store');
    await user.type(screen.getByLabelText(/Owner name/i), 'Anita Sharma');
    await user.type(screen.getByLabelText(/Store login email/i), 'anita@lakshmi.in');
    await user.type(screen.getByLabelText(/Password/i), 'short');
    await user.click(screen.getByRole('button', { name: /Create Store Account/i }));

    expect(await screen.findByRole('alert')).toHaveTextContent(/at least 8 characters/i);

    await user.clear(screen.getByLabelText(/Password/i));
    await user.type(screen.getByLabelText(/Password/i), 'ValidPass#2026');
    await user.click(screen.getByRole('button', { name: /Create Store Account/i }));

    expect((await screen.findAllByText('Lakshmi Kirana Store')).length).toBeGreaterThan(0);
  });

  it('logs out cleanly and clears session back to /login when backend returns 401', async () => {
    let return401 = false;
    const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (return401 && url.includes('/api/v1/sales/summary')) {
        return jsonResponse({ errorCode: 'TOKEN_EXPIRED', message: 'JWT expired' }, 401);
      }
      if (url.includes('/api/v1/auth/logout') && init?.method === 'POST') {
        return jsonResponse({ loggedOut: true, message: 'Signed out' });
      }
      if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
      if (url.includes('/api/v1/approvals')) return jsonResponse([]);
      if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
      if (url.includes('/api/v1/sales/summary')) {
        return jsonResponse({
          completedSalesCount: 0,
          completedSalesTotalInr: 0,
          cashCompletedTotalInr: 0,
          upiCompletedTotalInr: 0,
          udhaarCompletedTotalInr: 0,
          udhaarPaymentsCollectedInr: 0,
          moneyCollectedTotalInr: 0,
          outstandingUdhaarTotalInr: 0,
          cancelledSalesCount: 0,
          cancelledSalesTotalInr: 0,
        });
      }
      if (url.includes('/api/v1/activity/ai-telemetry')) {
        return jsonResponse({
          totalAiActions: 0,
          failedAiActions: 0,
          avgFirstAudioLatencyMs: 0,
          totalTokens: 0,
          totalEstimatedCostInr: 0,
          exactCostActions: 0,
          rangeCostActions: 0,
          unavailableCostActions: 0,
          totalEstimatedCostMinInr: 0,
          totalEstimatedCostMaxInr: 0,
          recentSessions: [],
        });
      }
      if (url.includes('/api/v1/activity')) return jsonResponse({ content: [] });
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderAuthed('/setup');

    expect(await screen.findByText(/anita@lakshmi\.in/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^Logout$/i }));

    expect(await screen.findByRole('heading', { name: /Store Login/i })).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([u]) => String(u).includes('/api/v1/auth/logout'))).toBe(true);

    // Trigger 401 on protected endpoint -> redirects to /login with expired-session prompt
    return401 = true;
    renderAuthed('/', 'expired-jwt-secret-value');
    expect(await screen.findByText(/Your store session expired or is no longer valid/i)).toBeInTheDocument();
  });

  it('acquires single-use WS ticket for voice socket without exposing JWT in WebSocket URL', async () => {
    const wsUrls: string[] = [];
    class SpyWebSocket {
      static CONNECTING = 0;
      static OPEN = 1;
      readyState = SpyWebSocket.CONNECTING;
      onopen: ((ev: Event) => void) | null = null;
      onmessage: ((ev: MessageEvent<string>) => void) | null = null;
      onerror: ((ev: Event) => void) | null = null;
      onclose: ((ev: CloseEvent) => void) | null = null;
      constructor(url: string) {
        wsUrls.push(url);
        setTimeout(() => {
          this.readyState = SpyWebSocket.OPEN;
          this.onopen?.(new Event('open'));
          this.onmessage?.({
            data: JSON.stringify({ type: 'session_ready', sessionId: 's1', storeName: TEST_STORE.name }),
          } as MessageEvent<string>);
        }, 0);
      }
      send() {}
      close() {}
    }

    vi.stubGlobal('WebSocket', SpyWebSocket as unknown as typeof WebSocket);
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/voice/status')) {
          return jsonResponse({
            geminiConfigured: true,
            modelId: 'gemini-3.1-flash-live-preview',
            inputSampleRateHz: 16000,
            outputSampleRateHz: 24000,
            wsPath: '/api/v1/voice/live',
          });
        }
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'one-time-ws-ticket-xyz', expiresInSeconds: 30, storeId: TEST_STORE.id });
        }
        return jsonResponse([]);
      })
    );

    const secretJwt = 'jwt-never-put-in-ws-url';
    renderAuthed('/voice', secretJwt);

    const user = userEvent.setup();
    const input = await screen.findByPlaceholderText(/Type Hindi \/ Hinglish command/i);
    await user.type(input, 'Namaste');
    await user.click(screen.getByRole('button', { name: /Send/i }));

    await waitFor(() => expect(wsUrls).toHaveLength(1));
    expect(wsUrls[0]).toContain('/api/v1/voice/live?ticket=one-time-ws-ticket-xyz');
    expect(wsUrls[0]).not.toContain(secretJwt);
  });

  it('shows loading during restoration and restores /sales?new=1 via GET /api/v1/auth/me under StrictMode', async () => {
    const futureExpiry = new Date(Date.now() + 60 * 60 * 1000).toISOString();
    window.sessionStorage.setItem(
      AUTH_SESSION_STORAGE_KEY,
      JSON.stringify({
        accessToken: 'stored-jwt-refresh-1',
        expiresAt: futureExpiry,
        storeId: TEST_STORE.id,
      })
    );

    let resolveMe!: (res: Response) => void;
    const meCalls: Array<{ auth?: string; storeId?: string }> = [];

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const headersObj = (init?.headers ?? {}) as Record<string, string>;
        if (url.includes('/api/v1/auth/me')) {
          meCalls.push({
            auth: headersObj.Authorization,
            storeId: headersObj['X-Store-Id'],
          });
          return new Promise<Response>((resolve) => {
            resolveMe = resolve;
          });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products')) return jsonResponse({ content: [] });
        if (url.includes('/api/v1/customers')) return jsonResponse({ content: [] });
        if (url.includes('/api/v1/sales/summary')) {
          return jsonResponse({
            completedSalesCount: 0,
            completedSalesTotalInr: 0,
            cashCompletedTotalInr: 0,
            upiCompletedTotalInr: 0,
            udhaarCompletedTotalInr: 0,
            udhaarPaymentsCollectedInr: 0,
            moneyCollectedTotalInr: 0,
            outstandingUdhaarTotalInr: 0,
            cancelledSalesCount: 0,
            cancelledSalesTotalInr: 0,
          });
        }
        if (url.includes('/api/v1/sales')) return jsonResponse({ content: [] });
        return jsonResponse({});
      })
    );

    function LocationEcho() {
      const loc = useLocation();
      return <div data-testid="loc-echo">{`${loc.pathname}${loc.search}${loc.hash}`}</div>;
    }

    render(
      <StrictMode>
        <AuthProvider>
          <StoreProvider>
            <MemoryRouter initialEntries={['/sales?new=1']}>
              <AppRoutes />
              <LocationEcho />
            </MemoryRouter>
          </StoreProvider>
        </AuthProvider>
      </StrictMode>
    );

    // While /auth/me is pending, ProtectedRoute shows loading UI and does not redirect to /login
    expect(screen.getByText(/Restoring store session/i)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: /Store Login/i })).not.toBeInTheDocument();
    await waitFor(() => expect(meCalls.length).toBeGreaterThanOrEqual(1));
    expect(meCalls[0].auth).toBe('Bearer stored-jwt-refresh-1');
    expect(meCalls[0].storeId).toBe(TEST_STORE.id);

    resolveMe(
      new Response(JSON.stringify(TEST_STORE), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );

    expect(await screen.findByRole('heading', { name: /Create Sale Bill/i })).toBeInTheDocument();
    expect(screen.getByTestId('loc-echo')).toHaveTextContent('/sales?new=1');

    // Persisted sessionStorage only holds minimal scalar fields (no store name or ownerName)
    const persistedRaw = window.sessionStorage.getItem(AUTH_SESSION_STORAGE_KEY) ?? '';
    expect(persistedRaw).toContain('stored-jwt-refresh-1');
    expect(persistedRaw).not.toContain('Lakshmi Kirana Store');
    expect(window.localStorage?.length ?? 0).toBe(0);
  });

  it('preserves nested voice draft pathname, query, and hash across restoration and failed-auth redirects', async () => {
    const draftId = 'dddd1111-1111-1111-1111-111111111111';
    const nestedUrl = `/voice/confirm?draftId=${draftId}#review`;

    function RouteSpy() {
      const loc = useLocation();
      return (
        <div
          data-testid="route-spy"
          data-path={`${loc.pathname}${loc.search}${loc.hash}`}
          data-from={(loc.state as { from?: string } | null)?.from ?? ''}
        />
      );
    }

    // 1. Valid session restores nested draft route cleanly
    window.sessionStorage.setItem(
      AUTH_SESSION_STORAGE_KEY,
      JSON.stringify({
        accessToken: 'stored-jwt-draft',
        expiresAt: new Date(Date.now() + 60 * 60 * 1000).toISOString(),
        storeId: TEST_STORE.id,
      })
    );

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/me')) return jsonResponse(TEST_STORE);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes(`/api/v1/voice/drafts/${draftId}`)) {
          return jsonResponse({
            id: draftId,
            actionType: 'SALE',
            status: 'READY',
            language: 'hinglish',
            rawTranscript: '2 maggi de do',
            structuredPayload: {
              kind: 'SALE',
              paymentMode: 'CASH',
              items: [{ productId: 'bbbb1005-1111-1111-1111-111111111111', productName: 'Maggi Masala 70g', quantity: 2, unitPriceInr: 14, lineTotalInr: 28 }],
              totalAmountInr: 28,
            },
            clarificationOptions: [],
            expiresAt: new Date(Date.now() + 30 * 60 * 1000).toISOString(),
            createdAt: new Date().toISOString(),
          });
        }
        return jsonResponse({});
      })
    );

    const { unmount } = render(
      <AuthProvider>
        <StoreProvider>
          <MemoryRouter initialEntries={[nestedUrl]}>
            <AppRoutes />
            <RouteSpy />
          </MemoryRouter>
        </StoreProvider>
      </AuthProvider>
    );

    expect(await screen.findByRole('heading', { name: /Sale Bill/i })).toBeInTheDocument();
    expect(screen.getByTestId('route-spy')).toHaveAttribute('data-path', nestedUrl);
    unmount();

    // 2. Unauthenticated visit to nested route preserves pathname+search+hash in redirect state
    window.sessionStorage.clear();
    render(
      <AuthProvider>
        <StoreProvider>
          <MemoryRouter initialEntries={[nestedUrl]}>
            <AppRoutes />
            <RouteSpy />
          </MemoryRouter>
        </StoreProvider>
      </AuthProvider>
    );

    expect(await screen.findByRole('heading', { name: /Store Login/i })).toBeInTheDocument();
    expect(screen.getByTestId('route-spy')).toHaveAttribute('data-from', nestedUrl);
  });

  it('clears expired stored token without calling /api/v1/auth/me and handles /auth/me 401 failure', async () => {
    window.sessionStorage.setItem(
      AUTH_SESSION_STORAGE_KEY,
      JSON.stringify({
        accessToken: 'expired-stored-jwt',
        expiresAt: new Date(Date.now() - 60_000).toISOString(),
        storeId: TEST_STORE.id,
      })
    );

    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/auth/me')) {
        return jsonResponse({ errorCode: 'INVALID_TOKEN', message: 'Invalid signature' }, 401);
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const { unmount } = renderUnauthed('/inventory');
    expect(await screen.findByRole('heading', { name: /Store Login/i })).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
    expect(window.sessionStorage.getItem(AUTH_SESSION_STORAGE_KEY)).toBeNull();
    unmount();

    // Now test unexpired stored token rejected with 401 by /auth/me
    window.sessionStorage.setItem(
      AUTH_SESSION_STORAGE_KEY,
      JSON.stringify({
        accessToken: 'revoked-stored-jwt',
        expiresAt: new Date(Date.now() + 60 * 60 * 1000).toISOString(),
        storeId: TEST_STORE.id,
      })
    );

    renderUnauthed('/inventory');
    expect(await screen.findByRole('heading', { name: /Store Login/i })).toBeInTheDocument();
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(window.sessionStorage.getItem(AUTH_SESSION_STORAGE_KEY)).toBeNull();
  });

  it('preserves intended destination across Login -> Register link and after login or registration, and clears sessionStorage cleanly on logout', async () => {
    const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes('/api/v1/auth/register')) {
        return jsonResponse(
          {
            accessToken: 'jwt-reg-dest-1',
            tokenType: 'Bearer',
            expiresInSeconds: 28800,
            expiresAt: new Date(Date.now() + 3600_000).toISOString(),
            store: TEST_STORE,
          },
          201
        );
      }
      if (url.includes('/api/v1/auth/logout') && init?.method === 'POST') {
        return jsonResponse({ errorCode: 'TOKEN_EXPIRED', message: 'Expired' }, 401);
      }
      if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
      if (url.includes('/api/v1/approvals')) return jsonResponse([]);
      if (url.includes('/api/v1/customers')) return jsonResponse({ content: [] });
      if (url.includes('/api/v1/sales/summary')) {
        return jsonResponse({
          completedSalesCount: 0,
          completedSalesTotalInr: 0,
          cashCompletedTotalInr: 0,
          upiCompletedTotalInr: 0,
          udhaarCompletedTotalInr: 0,
          udhaarPaymentsCollectedInr: 0,
          moneyCollectedTotalInr: 0,
          outstandingUdhaarTotalInr: 0,
          cancelledSalesCount: 0,
          cancelledSalesTotalInr: 0,
        });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    function PathDisplay() {
      const loc = useLocation();
      return <div data-testid="dest-path">{`${loc.pathname}${loc.search}${loc.hash}`}</div>;
    }

    const user = userEvent.setup();
    render(
      <AuthProvider>
        <StoreProvider>
          <MemoryRouter initialEntries={['/udhaar?filter=near-limit#top']}>
            <AppRoutes />
            <PathDisplay />
          </MemoryRouter>
        </StoreProvider>
      </AuthProvider>
    );

    // Redirected to /login, navigate to /register preserving destination, then complete registration
    await screen.findByRole('heading', { name: /Store Login/i });
    await user.click(screen.getByRole('link', { name: /Register New Store Account/i }));
    await screen.findByRole('heading', { name: /Create Store Account/i });

    await user.type(screen.getByLabelText(/Store name/i), 'Lakshmi Kirana Store');
    await user.type(screen.getByLabelText(/Owner name/i), 'Anita Sharma');
    await user.type(screen.getByLabelText(/Store login email/i), 'anita@lakshmi.in');
    await user.type(screen.getByLabelText(/Password/i), 'StrongPass#2026');
    await user.click(screen.getByRole('button', { name: /Create Store Account/i }));

    await waitFor(() => expect(screen.getByTestId('dest-path')).toHaveTextContent('/udhaar?filter=near-limit#top'));
    expect(window.sessionStorage.getItem(AUTH_SESSION_STORAGE_KEY)).toContain('jwt-reg-dest-1');

    // Intentional logout clears sessionStorage and does NOT show session-expired banner even if backend returns 401
    await user.click(screen.getAllByRole('button', { name: /^Logout$/i })[0]);
    expect(await screen.findByRole('heading', { name: /Store Login/i })).toBeInTheDocument();
    expect(window.sessionStorage.getItem(AUTH_SESSION_STORAGE_KEY)).toBeNull();
    expect(screen.queryByText(/session expired/i)).not.toBeInTheDocument();
  });

  it('preserves destination after Login and rejects external redirect targets safely', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/login')) {
          return jsonResponse({
            accessToken: 'jwt-login-dest-1',
            tokenType: 'Bearer',
            expiresInSeconds: 28800,
            expiresAt: new Date(Date.now() + 3600_000).toISOString(),
            store: TEST_STORE,
          });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(TEST_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products')) return jsonResponse({ content: [] });
        if (url.includes('/api/v1/sales/summary')) {
          return jsonResponse({
            completedSalesCount: 0,
            completedSalesTotalInr: 0,
            cashCompletedTotalInr: 0,
            upiCompletedTotalInr: 0,
            udhaarCompletedTotalInr: 0,
            udhaarPaymentsCollectedInr: 0,
            moneyCollectedTotalInr: 0,
            outstandingUdhaarTotalInr: 0,
            cancelledSalesCount: 0,
            cancelledSalesTotalInr: 0,
          });
        }
        if (url.includes('/api/v1/activity')) return jsonResponse({ content: [] });
        return jsonResponse([]);
      })
    );

    function PathDisplay() {
      const loc = useLocation();
      return <div data-testid="login-dest">{`${loc.pathname}${loc.search}${loc.hash}`}</div>;
    }

    // 1. Login after redirect from /inventory?tab=low#alerts navigates directly there
    const user = userEvent.setup();
    const { unmount } = render(
      <AuthProvider>
        <StoreProvider>
          <MemoryRouter initialEntries={['/inventory?tab=low#alerts']}>
            <AppRoutes />
            <PathDisplay />
          </MemoryRouter>
        </StoreProvider>
      </AuthProvider>
    );

    await screen.findByRole('heading', { name: /Store Login/i });
    await user.type(screen.getByLabelText(/Store login email/i), 'anita@lakshmi.in');
    await user.type(screen.getByLabelText(/^Password$/i), 'ValidPass#2026');
    await user.click(screen.getByRole('button', { name: /Sign In to Store/i }));

    await waitFor(() => expect(screen.getByTestId('login-dest')).toHaveTextContent('/inventory?tab=low#alerts'));
    unmount();

    // 2. Unsafe protocol-relative destination in router state falls back safely to /
    window.sessionStorage.clear();
    render(
      <AuthProvider>
        <StoreProvider>
          <MemoryRouter initialEntries={[{ pathname: '/login', state: { from: '//evil.example/phish' } }]}>
            <AppRoutes />
            <PathDisplay />
          </MemoryRouter>
        </StoreProvider>
      </AuthProvider>
    );

    await screen.findByRole('heading', { name: /Store Login/i });
    await user.type(screen.getByLabelText(/Store login email/i), 'anita@lakshmi.in');
    await user.type(screen.getByLabelText(/^Password$/i), 'ValidPass#2026');
    await user.click(screen.getByRole('button', { name: /Sign In to Store/i }));

    await waitFor(() => expect(screen.getByTestId('login-dest')).toHaveTextContent('/'));
  });

  it('populates RegisterPage preferred language dropdown strictly from backend /api/v1/auth/languages and submits selected code', async () => {
    const backendLanguages = [
      { code: 'hinglish', label: 'Hinglish' },
      { code: 'pa', label: 'ਪੰਜਾਬੀ (Punjabi)' },
      { code: 'gu', label: 'ગુજરાતી (Gujarati)' },
    ];
    let submittedPayload: Record<string, unknown> | null = null;
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/languages')) {
          return jsonResponse(backendLanguages);
        }
        if (url.includes('/api/v1/auth/register') && init?.method === 'POST') {
          submittedPayload = JSON.parse(String(init.body || '{}')) as Record<string, unknown>;
          return jsonResponse(
            {
              accessToken: 'jwt-new-pa',
              tokenType: 'Bearer',
              expiresInSeconds: 28800,
              store: { ...TEST_STORE, preferredLanguage: String(submittedPayload.preferredLanguage) },
            },
            201
          );
        }
        if (url.includes('/api/v1/stores/current')) {
          return jsonResponse({ ...TEST_STORE, preferredLanguage: 'pa' });
        }
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/sales/summary')) return jsonResponse({});
        if (url.includes('/api/v1/sales/recent')) return jsonResponse([]);
        if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
        if (url.includes('/api/v1/customers/payments/recent')) return jsonResponse([]);
        return jsonResponse({});
      })
    );

    const user = userEvent.setup();
    renderUnauthed('/register');

    const langSelect = (await screen.findByLabelText('Preferred language')) as HTMLSelectElement;
    await waitFor(() => {
      expect(Array.from(langSelect.options).map((o) => o.value)).toEqual(['hinglish', 'pa', 'gu']);
    });

    await user.type(screen.getByPlaceholderText(/Sharma Kirana/i), 'Khalsa Kirana');
    await user.type(screen.getByPlaceholderText(/Rajesh Sharma/i), 'Gurpreet Singh');
    await user.type(screen.getByPlaceholderText(/owner@yourstore\.in/i), 'gurpreet@khalsa.in');
    await user.type(screen.getByPlaceholderText(/Create a strong password/i), 'StrongPass#1');
    await user.selectOptions(langSelect, 'pa');
    await user.click(screen.getByRole('button', { name: /Create Store Account/i }));

    await waitFor(() => expect(submittedPayload?.preferredLanguage).toBe('pa'));
  });

  it('toggles password visibility on both LoginPage and RegisterPage so users can verify typed passwords', async () => {
    vi.stubGlobal('fetch', vi.fn(() => jsonResponse([])));
    const user = userEvent.setup();

    const { unmount } = renderUnauthed('/login');
    const loginPassword = (await screen.findByLabelText(/^Password$/i)) as HTMLInputElement;
    expect(loginPassword.type).toBe('password');

    const loginToggle = screen.getByRole('button', { name: /Reveal typed input/i });
    await user.click(loginToggle);
    expect(loginPassword.type).toBe('text');
    expect(screen.getByRole('button', { name: /Mask typed input/i })).toHaveAttribute('aria-pressed', 'true');

    await user.click(screen.getByRole('button', { name: /Mask typed input/i }));
    expect(loginPassword.type).toBe('password');
    unmount();

    renderUnauthed('/register');
    const regPassword = (await screen.findByLabelText(/Password \(min 8 characters\)/i)) as HTMLInputElement;
    expect(regPassword.type).toBe('password');

    await user.type(regPassword, 'MySecret#99');
    await user.click(screen.getByRole('button', { name: /Reveal typed input/i }));
    expect(regPassword.type).toBe('text');
    expect(regPassword.value).toBe('MySecret#99');

    await user.click(screen.getByRole('button', { name: /Mask typed input/i }));
    expect(regPassword.type).toBe('password');
  });
});
