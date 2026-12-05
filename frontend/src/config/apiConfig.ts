const DEV_DEFAULT_API_BASE_URL = 'http://localhost:8080';

export interface ApiConfigOverrides {
  apiBaseUrl?: string | null;
  isProd?: boolean;
}

export function resolveApiBaseUrl(overrides?: ApiConfigOverrides): string {
  const rawValue =
    overrides && 'apiBaseUrl' in overrides ? overrides.apiBaseUrl : import.meta.env.VITE_API_BASE_URL;
  const isProd = overrides?.isProd ?? Boolean(import.meta.env.PROD);

  const trimmed = typeof rawValue === 'string' ? rawValue.trim() : '';
  if (!trimmed) {
    if (isProd) {
      throw new Error(
        'Missing VITE_API_BASE_URL configuration. Production builds cannot fall back to localhost and must set VITE_API_BASE_URL (for example https://api.example.com).',
      );
    }
    return DEV_DEFAULT_API_BASE_URL;
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new Error(
      `Invalid VITE_API_BASE_URL configuration ("${trimmed}"). Expected a valid http:// or https:// backend URL.`,
    );
  }

  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new Error(
      `Invalid VITE_API_BASE_URL protocol "${parsed.protocol}". Expected http: or https:.`,
    );
  }
  if (!parsed.host) {
    throw new Error(
      `Invalid VITE_API_BASE_URL configuration ("${trimmed}"). Hostname is required.`,
    );
  }
  if (parsed.username || parsed.password || parsed.search || parsed.hash) {
    throw new Error(
      `Invalid VITE_API_BASE_URL configuration ("${trimmed}"). Backend base URL must not include credentials, query params, or fragments.`,
    );
  }

  const normalizedPath = parsed.pathname === '/' ? '' : parsed.pathname.replace(/\/+$/, '');
  return `${parsed.origin}${normalizedPath}`;
}

export function resolveWebSocketBaseUrl(overrides?: ApiConfigOverrides): string {
  const httpBase = resolveApiBaseUrl(overrides);
  if (httpBase.startsWith('https://')) {
    return `wss://${httpBase.slice('https://'.length)}`;
  }
  return `ws://${httpBase.slice('http://'.length)}`;
}

export function getApiBaseUrl(): string {
  return resolveApiBaseUrl();
}

export function getWebSocketBaseUrl(): string {
  return resolveWebSocketBaseUrl();
}
