import { getApiBaseUrl, resolveApiBaseUrl } from '../config/apiConfig';
import type { ApiErrorPayload } from '../types/api';

export { getApiBaseUrl, resolveApiBaseUrl };

export class ApiClientError extends Error {
  readonly status: number;
  readonly errorCode: string;
  readonly details: Record<string, string>;
  readonly correlationId?: string;
  readonly isNetworkError: boolean;

  constructor(options: {
    status: number;
    errorCode: string;
    message: string;
    details?: Record<string, string>;
    correlationId?: string;
    isNetworkError?: boolean;
  }) {
    super(options.message);
    this.name = 'ApiClientError';
    this.status = options.status;
    this.errorCode = options.errorCode;
    this.details = options.details ?? {};
    this.correlationId = options.correlationId;
    this.isNetworkError = Boolean(options.isNetworkError);
  }
}

export const GENERIC_SERVER_UNREACHABLE_MESSAGE =
  'Unable to reach the server. Please try again in a moment.';

const DEFAULT_REQUEST_TIMEOUT_MS = 15000;

function generateCorrelationId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `corr-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

function sanitizeUserErrorMessage(raw: string | undefined | null): string {
  if (!raw || !raw.trim()) {
    return GENERIC_SERVER_UNREACHABLE_MESSAGE;
  }
  const msg = raw.trim();
  if (/localhost|127\.0\.0\.1|spring\s*boot|\/api\/v1\//i.test(msg)) {
    return GENERIC_SERVER_UNREACHABLE_MESSAGE;
  }
  return msg;
}

function isNetworkFailureError(err: unknown): boolean {
  if (err instanceof ApiClientError) {
    return err.isNetworkError;
  }
  if (err instanceof TypeError) {
    return true;
  }
  if (err instanceof DOMException && (err.name === 'AbortError' || err.name === 'TimeoutError')) {
    return true;
  }
  if (err instanceof Error) {
    const msg = err.message.toLowerCase();
    return (
      msg.includes('failed to fetch') ||
      msg.includes('networkerror') ||
      msg.includes('econnrefused') ||
      msg.includes('load failed') ||
      msg.includes('timed out') ||
      msg.includes('timeout')
    );
  }
  return false;
}

export interface ApiAuthBinding {
  getAuthState: () => { accessToken: string | null; storeId: string | null };
  onUnauthorized?: () => void;
}

let authBinding: ApiAuthBinding = {
  getAuthState: () => ({ accessToken: null, storeId: null }),
};

export function configureApiAuth(binding: ApiAuthBinding): void {
  authBinding = binding;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  idempotencyKey?: string;
  headers?: Record<string, string>;
  signal?: AbortSignal;
  timeoutMs?: number;
  skipAuth?: boolean;
  skipStoreHeader?: boolean;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const url = `${getApiBaseUrl()}${path}`;
  const correlationId = generateCorrelationId();

  const headers: Record<string, string> = {
    'X-Correlation-Id': correlationId,
    ...(options.headers ?? {}),
  };

  if (!options.skipAuth) {
    const auth = authBinding.getAuthState();
    if (auth.accessToken && !headers.Authorization) {
      headers.Authorization = `Bearer ${auth.accessToken}`;
    }
    if (!options.skipStoreHeader && auth.storeId && !headers['X-Store-Id']) {
      headers['X-Store-Id'] = auth.storeId;
    }
  }

  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (options.idempotencyKey) {
    headers['Idempotency-Key'] = options.idempotencyKey;
  }

  const controller = new AbortController();
  let timedOut = false;
  const timeoutMs = options.timeoutMs ?? DEFAULT_REQUEST_TIMEOUT_MS;
  const timeoutId =
    timeoutMs > 0
      ? window.setTimeout(() => {
          timedOut = true;
          controller.abort();
        }, timeoutMs)
      : undefined;

  const onCallerAbort = () => controller.abort();
  if (options.signal) {
    if (options.signal.aborted) {
      if (timeoutId !== undefined) window.clearTimeout(timeoutId);
      throw new DOMException('Aborted', 'AbortError');
    }
    options.signal.addEventListener('abort', onCallerAbort, { once: true });
  }

  let response: Response;
  try {
    response = await fetch(url, {
      method: options.method ?? 'GET',
      headers,
      cache: 'no-store',
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: controller.signal,
    });
  } catch (err) {
    if (options.signal?.aborted && !timedOut) {
      throw err;
    }
    if (import.meta.env.DEV) {
      console.warn('API connection error', {
        correlationId,
        errorCode: timedOut ? 'REQUEST_TIMEOUT' : 'BACKEND_UNAVAILABLE',
      });
    }
    throw new ApiClientError({
      status: 0,
      errorCode: timedOut ? 'REQUEST_TIMEOUT' : 'BACKEND_UNAVAILABLE',
      message: GENERIC_SERVER_UNREACHABLE_MESSAGE,
      correlationId,
      isNetworkError: true,
    });
  } finally {
    if (timeoutId !== undefined) {
      window.clearTimeout(timeoutId);
    }
    options.signal?.removeEventListener('abort', onCallerAbort);
  }

  const responseCorrelationId = response.headers.get('X-Correlation-Id') ?? correlationId;

  if (!response.ok) {
    let parsed: ApiErrorPayload | null = null;
    try {
      parsed = (await response.json()) as ApiErrorPayload;
    } catch {
      parsed = null;
    }

    if ((response.status === 502 || response.status === 503 || response.status === 504) && !parsed?.message) {
      throw new ApiClientError({
        status: response.status,
        errorCode: 'BACKEND_UNAVAILABLE',
        message: GENERIC_SERVER_UNREACHABLE_MESSAGE,
        correlationId: responseCorrelationId,
        isNetworkError: true,
      });
    }

    if (response.status === 401 && !options.skipAuth) {
      authBinding.onUnauthorized?.();
    }

    throw new ApiClientError({
      status: response.status,
      errorCode: parsed?.errorCode ?? `HTTP_${response.status}`,
      message: parsed?.message
        ? sanitizeUserErrorMessage(parsed.message)
        : `Request could not be completed (${response.status}). Please try again.`,
      details: parsed?.details,
      correlationId: parsed?.correlationId ?? responseCorrelationId,
    });
  }

  if (response.status === 204) {
    return undefined as T;
  }

  return (await response.json()) as T;
}

export function getErrorMessage(err: unknown): string {
  if (err instanceof ApiClientError) {
    if (err.isNetworkError) {
      return GENERIC_SERVER_UNREACHABLE_MESSAGE;
    }
    const baseMsg = sanitizeUserErrorMessage(err.message);
    const fieldMsgs = Object.entries(err.details)
      .map(([field, msg]) => `${field}: ${sanitizeUserErrorMessage(msg)}`)
      .join(', ');
    return fieldMsgs ? `${baseMsg} (${fieldMsgs})` : baseMsg;
  }
  if (isNetworkFailureError(err)) {
    return GENERIC_SERVER_UNREACHABLE_MESSAGE;
  }
  if (err instanceof Error) {
    return sanitizeUserErrorMessage(err.message);
  }
  return 'An unexpected error occurred. Please try again.';
}
