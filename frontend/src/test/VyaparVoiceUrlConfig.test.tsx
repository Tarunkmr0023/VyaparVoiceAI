import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  getApiBaseUrl,
  getWebSocketBaseUrl,
  resolveApiBaseUrl,
  resolveWebSocketBaseUrl,
} from '../config/apiConfig';
import { apiRequest } from '../services/apiClient';
import { buildVoiceWebSocketUrl, VoiceSocketClient } from '../services/voiceSocket';
import { authApi } from '../services/vyaparApi';

function okJson(body: unknown) {
  return Promise.resolve(
    new Response(JSON.stringify(body), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    })
  );
}

describe('Environment-driven Frontend API & WebSocket URL Configuration', () => {
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('defaults to localhost:8080 in development/test and fails clearly if production VITE_API_BASE_URL is missing or invalid', () => {
    expect(resolveApiBaseUrl({ apiBaseUrl: undefined, isProd: false })).toBe('http://localhost:8080');
    expect(resolveApiBaseUrl({ apiBaseUrl: '', isProd: false })).toBe('http://localhost:8080');
    expect(resolveWebSocketBaseUrl({ apiBaseUrl: undefined, isProd: false })).toBe('ws://localhost:8080');

    expect(() => resolveApiBaseUrl({ apiBaseUrl: undefined, isProd: true })).toThrow(/Missing VITE_API_BASE_URL/i);
    expect(() => resolveApiBaseUrl({ apiBaseUrl: '   ', isProd: true })).toThrow(/Missing VITE_API_BASE_URL/i);
    expect(() => resolveApiBaseUrl({ apiBaseUrl: 'not-a-valid-url', isProd: true })).toThrow(/Invalid VITE_API_BASE_URL/i);
    expect(() => resolveApiBaseUrl({ apiBaseUrl: 'ftp://api.vyaparvoice.example', isProd: true })).toThrow(/protocol/i);
    expect(() => resolveApiBaseUrl({ apiBaseUrl: 'https://user:pass@api.vyaparvoice.example', isProd: true })).toThrow(
      /credentials, query params, or fragments/i
    );

    expect(resolveApiBaseUrl({ apiBaseUrl: 'https://api.vyaparvoice.example///', isProd: true })).toBe(
      'https://api.vyaparvoice.example'
    );
    expect(resolveWebSocketBaseUrl({ apiBaseUrl: 'https://api.vyaparvoice.example/', isProd: true })).toBe(
      'wss://api.vyaparvoice.example'
    );
    expect(resolveWebSocketBaseUrl({ apiBaseUrl: 'http://staging.vyaparvoice.example:8080/', isProd: true })).toBe(
      'ws://staging.vyaparvoice.example:8080'
    );
  });

  it('routes REST API, login, register, /auth/me, logout, and WebSocket connections through configured VITE_API_BASE_URL', async () => {
    vi.stubEnv('VITE_API_BASE_URL', 'https://api.vyaparvoice.example/');

    expect(getApiBaseUrl()).toBe('https://api.vyaparvoice.example');
    expect(getWebSocketBaseUrl()).toBe('wss://api.vyaparvoice.example');
    expect(buildVoiceWebSocketUrl('ticket-abc')).toBe(
      'wss://api.vyaparvoice.example/api/v1/voice/live?ticket=ticket-abc'
    );

    const requestedUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        requestedUrls.push(String(input));
        return okJson({ ok: true });
      })
    );

    await apiRequest('/api/v1/products');
    await authApi.login({ email: 'owner@store.in', password: 'Password#1' });
    await authApi.register({
      storeName: 'Test Store',
      ownerName: 'Owner',
      email: 'owner@store.in',
      password: 'Password#1',
    });
    await authApi.me({ accessToken: 'jwt-1', storeId: 'store-1' });
    await authApi.logout({ accessToken: 'jwt-1', storeId: 'store-1' });

    expect(requestedUrls).toEqual([
      'https://api.vyaparvoice.example/api/v1/products',
      'https://api.vyaparvoice.example/api/v1/auth/login',
      'https://api.vyaparvoice.example/api/v1/auth/register',
      'https://api.vyaparvoice.example/api/v1/auth/me',
      'https://api.vyaparvoice.example/api/v1/auth/logout',
    ]);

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
      }
      send() {}
      close() {}
    }
    vi.stubGlobal('WebSocket', SpyWebSocket as unknown as typeof WebSocket);

    const client = new VoiceSocketClient();
    client.connect('hinglish', 'ws-ticket-999', {
      onEvent: () => {},
      onClose: () => {},
      onError: () => {},
    });

    expect(wsUrls).toEqual([
      'wss://api.vyaparvoice.example/api/v1/voice/live?ticket=ws-ticket-999',
    ]);
  });
});
