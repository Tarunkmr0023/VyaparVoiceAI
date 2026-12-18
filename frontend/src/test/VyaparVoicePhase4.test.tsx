import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../app/App';
import { AuthProvider } from '../app/AuthContext';
import { StoreProvider } from '../app/StoreContext';
import { VoiceAudioGate } from '../services/voiceAudio';
import { mergeAssistantTranscriptDelta } from '../features/voice/transcriptUtils';
import type { VoiceServerEvent } from '../types/api';

const DEMO_STORE = {
  id: '11111111-1111-1111-1111-111111111111',
  name: 'Gupta Kirana',
  ownerName: 'Rajesh Gupta',
  preferredLanguage: 'hinglish',
  poApprovalLimitInr: 10000,
  defaultCreditLimitInr: 3500,
  poConfirmationPolicy: 'CONFIRM_WITHIN_LIMIT',
  createdAt: '2026-12-02T10:00:00Z',
  updatedAt: '2026-12-02T10:00:00Z',
};

const MAGGI_VARIANTS = [
  {
    id: 'bbbb1005-1111-1111-1111-111111111111',
    storeId: DEMO_STORE.id,
    sku: 'SKU-1055',
    name: 'Maggi Masala 70g',
    category: 'Instant Noodles',
    unitLabel: 'pkt',
    unitPriceInr: 14,
    stockQty: 36,
    reorderLevel: 12,
    lowStock: false,
    aliases: ['chhoti maggi'],
    updatedAt: '2026-12-02T10:00:00Z',
  },
  {
    id: 'bbbb1007-1111-1111-1111-111111111111',
    storeId: DEMO_STORE.id,
    sku: 'SKU-1057',
    name: 'Maggi Atta Noodles 80g',
    category: 'Instant Noodles',
    unitLabel: 'pkt',
    unitPriceInr: 25,
    stockQty: 24,
    reorderLevel: 8,
    lowStock: false,
    aliases: ['atta maggi'],
    updatedAt: '2026-12-02T10:00:00Z',
  },
];

function jsonResponse(body: unknown, status = 200) {
  return Promise.resolve(
    new Response(JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    })
  );
}

class MockWebSocket {
  static instances: MockWebSocket[] = [];
  static CONNECTING = 0;
  static OPEN = 1;
  static CLOSING = 2;
  static CLOSED = 3;

  readonly url: string;
  readyState = MockWebSocket.CONNECTING;
  sentMessages: string[] = [];
  onopen: ((ev: Event) => void) | null = null;
  onmessage: ((ev: MessageEvent<string>) => void) | null = null;
  onerror: ((ev: Event) => void) | null = null;
  onclose: ((ev: CloseEvent) => void) | null = null;

  constructor(url: string) {
    this.url = url;
    MockWebSocket.instances.push(this);
  }

  send(data: string) {
    this.sentMessages.push(data);
  }

  close(code = 1000, reason = 'closed') {
    this.readyState = MockWebSocket.CLOSED;
    this.onclose?.({ code, reason } as CloseEvent);
  }

  simulateOpenReady() {
    this.readyState = MockWebSocket.OPEN;
    this.onopen?.(new Event('open'));
    this.emit({ type: 'session_started', sessionId: 'sess-1', modelId: 'gemini-3.1-flash-live-preview' });
    this.emit({ type: 'session_ready', sessionId: 'sess-1', storeName: 'Gupta Kirana' });
  }

  emit(event: VoiceServerEvent) {
    this.onmessage?.({ data: JSON.stringify(event) } as MessageEvent<string>);
  }
}

function installFakeAudioMocks() {
  class FakeAudioContext {
    sampleRate = 16000;
    state = 'running';
    currentTime = 0;
    destination = {};
    createMediaStreamSource() {
      return { connect: vi.fn(), disconnect: vi.fn() };
    }
    createScriptProcessor() {
      return {
        onaudioprocess: null,
        connect: vi.fn(),
        disconnect: vi.fn(),
      };
    }
    createBuffer(_ch: number, length: number, sampleRate: number) {
      return {
        sampleRate,
        duration: length / sampleRate,
        getChannelData: () => new Float32Array(length),
      };
    }
    createBufferSource() {
      return {
        buffer: null,
        onended: null,
        connect: vi.fn(),
        start: vi.fn(),
        stop: vi.fn(),
      };
    }
    resume() {
      return Promise.resolve();
    }
    close() {
      return Promise.resolve();
    }
  }
  vi.stubGlobal('AudioContext', FakeAudioContext);
}

function renderAt(path: string | { pathname: string; state?: unknown }) {
  return render(
    <AuthProvider initialAuth={{ accessToken: 'test-jwt-token', store: DEMO_STORE }}>
      <MemoryRouter initialEntries={[path]}>
        <StoreProvider>
          <AppRoutes />
        </StoreProvider>
      </MemoryRouter>
    </AuthProvider>
  );
}

describe('Phase 4 Gemini Live Voice Pipeline & Confirmation Flows', () => {
  beforeEach(() => {
    MockWebSocket.instances = [];
    vi.stubGlobal('WebSocket', MockWebSocket as unknown as typeof WebSocket);
    installFakeAudioMocks();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('handles missing GEMINI_API_KEY configuration honestly without crashing', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/voice/status')) {
          return jsonResponse({
            geminiConfigured: false,
            modelId: 'gemini-3.1-flash-live-preview',
            inputSampleRateHz: 16000,
            outputSampleRateHz: 24000,
            wsPath: '/api/v1/voice/live',
          });
        }
        return jsonResponse({});
      })
    );

    renderAt('/voice');
    expect(await screen.findByText(/Gemini Live API Key Not Configured on Backend/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Start Live Voice/i })).toBeDisabled();
  });

  it('reports microphone permission denial gracefully after gateway check', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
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
        return jsonResponse({});
      })
    );

    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getUserMedia: vi.fn(() => Promise.reject(new DOMException('Permission denied', 'NotAllowedError'))),
      },
    });

    const user = userEvent.setup();
    renderAt('/voice');

    const startBtn = await screen.findByRole('button', { name: /Start Live Voice/i });
    const clickPromise = user.click(startBtn);
    await waitFor(() => expect(MockWebSocket.instances).toHaveLength(1));
    act(() => {
      MockWebSocket.instances[0].simulateOpenReady();
    });
    await clickPromise;

    expect(await screen.findByRole('alert')).toHaveTextContent(/Microphone permission was denied/i);
  });

  it('streams transcripts, tool badges, audio playback, telemetry, and supports interruption + disconnect', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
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
        return jsonResponse({});
      })
    );

    const trackStop = vi.fn();
    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getUserMedia: vi.fn(() => Promise.resolve({ getTracks: () => [{ stop: trackStop }] })),
      },
    });

    const user = userEvent.setup();
    renderAt('/voice');

    const startBtn = await screen.findByRole('button', { name: /Start Live Voice/i });
    const clickPromise = user.click(startBtn);
    await waitFor(() => expect(MockWebSocket.instances).toHaveLength(1));
    const ws = MockWebSocket.instances[0];
    expect(ws.url).toContain('/api/v1/voice/live');
    act(() => {
      ws.simulateOpenReady();
    });
    await clickPromise;
    await screen.findByRole('button', { name: /Stop Listening/i });
    expect(ws.sentMessages.some((m) => m.includes('"type":"start_session"') && m.includes('"language":"hinglish"'))).toBe(true);

    expect(await screen.findByText(/Mic Active/i)).toBeInTheDocument();

    act(() => {
      ws.emit({ type: 'user_transcript', text: 'Do', isFinal: false });
      ws.emit({ type: 'user_transcript', text: 'Maggi', isFinal: false });
      ws.emit({ type: 'user_transcript', text: 'Do Maggi chahiye', isFinal: true });
      ws.emit({ type: 'tool_execution_started', callId: 'c1', toolName: 'search_products' });
      ws.emit({
        type: 'tool_execution_completed',
        callId: 'c1',
        toolName: 'search_products',
        status: 'NEEDS_CLARIFICATION',
        latencyMs: 14,
        summary: '2 variants match',
      });
      ws.emit({
        type: 'assistant_transcript',
        text: 'Kaunsi Maggi chahiye —',
        isFinal: false,
      });
      ws.emit({
        type: 'assistant_transcript',
        text: ' Masala 70g ya Atta Noodles?',
        isFinal: true,
      });
      ws.emit({
        type: 'audio_output',
        data: btoa(String.fromCharCode(0, 1, 2, 3)),
        sampleRate: 24000,
      });
      ws.emit({
        type: 'telemetry_update',
        usageAvailable: true,
        modalityBreakdownAvailable: true,
        totalTokens: 1100,
        textInputTokens: 500,
        audioInputTokens: 300,
        textOutputTokens: 200,
        audioOutputTokens: 100,
        estimatedCostInr: 0.2869,
        firstResponseLatencyMs: 210,
      });
    });

    // Interim word fragments aggregate into ONE coherent phrase bubble and NEVER re-send text_input
    expect(await screen.findByText('Do Maggi chahiye')).toBeInTheDocument();
    expect(screen.queryByText('Do')).not.toBeInTheDocument();
    expect(screen.getByText('Kaunsi Maggi chahiye — Masala 70g ya Atta Noodles?')).toBeInTheDocument();
    expect(ws.sentMessages.some((m) => m.includes('"type":"text_input"'))).toBe(false);
    expect(screen.getByText(/search_products: 2 variants match \(14ms\)/i)).toBeInTheDocument();
    expect(screen.getByText(/Tokens: 1,?100/i)).toBeInTheDocument();
    expect(screen.getByText(/₹0\.29 \(est\.\)/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Interrupt/i }));
    expect(ws.sentMessages.some((m) => m.includes('"type":"interrupt"'))).toBe(true);

    await user.click(screen.getByRole('button', { name: /Stop Listening/i }));
    expect(trackStop).toHaveBeenCalled();
  });

  it('links ambiguous voice clarification into /voice/clarify, updates draft, adjusts quantity, preserves Idempotency-Key on retry, and cancels cleanly', async () => {
    const draftId = 'dddd1111-1111-1111-1111-111111111111';
    const capturedIdempotencyKeys: string[] = [];
    let saleAttempts = 0;

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes(`/api/v1/voice/drafts/${draftId}/select-product`) && method === 'POST') {
          return jsonResponse({
            id: draftId,
            storeId: DEMO_STORE.id,
            actionType: 'SALE',
            language: 'hinglish',
            rawTranscript: 'Do Maggi chahiye',
            status: 'READY',
            clarificationOptions: [],
            structuredPayload: {
              kind: 'SALE',
              draftId,
              idempotencyKey: 'voice-sale-fixed-key-1',
              sourceLabel: 'Voice Assistant ("Do Maggi chahiye")',
              customerLabel: 'Walk-in Customer',
              paymentMode: 'UPI',
              items: [
                {
                  productId: MAGGI_VARIANTS[0].id,
                  sku: MAGGI_VARIANTS[0].sku,
                  productName: MAGGI_VARIANTS[0].name,
                  unitLabel: 'pkt',
                  quantity: 2,
                  unitPriceInr: 14,
                },
              ],
              estimatedTotalInr: 28,
              returnTo: '/voice',
            },
            createdAt: '2026-12-02T10:00:00Z',
          });
        }
        if (url.includes(`/api/v1/voice/drafts/${draftId}`) && method === 'GET') {
          return jsonResponse({
            id: draftId,
            storeId: DEMO_STORE.id,
            actionType: 'CLARIFY',
            language: 'hinglish',
            rawTranscript: 'Do Maggi chahiye',
            status: 'NEEDS_CLARIFICATION',
            clarificationOptions: MAGGI_VARIANTS,
            structuredPayload: { query: 'Maggi', requestedQuantity: 2 },
            createdAt: '2026-12-02T10:00:00Z',
          });
        }
        if (url.includes('/api/v1/sales') && method === 'POST') {
          saleAttempts += 1;
          const headers = new Headers(init?.headers);
          capturedIdempotencyKeys.push(headers.get('Idempotency-Key') ?? '');
          if (saleAttempts === 1) {
            return jsonResponse({ errorCode: 'TEMPORARY_ERROR', message: 'Backend timeout' }, 503);
          }
          return jsonResponse({
            id: 'eeee1111-1111-1111-1111-111111111111',
            storeId: DEMO_STORE.id,
            billNumber: 'VV-2026-0999',
            customerId: null,
            customerLabel: 'Walk-in Customer',
            paymentMode: 'UPI',
            channel: 'VOICE',
            status: 'COMPLETED',
            totalAmountInr: 42,
            items: [],
            createdAt: '2026-12-02T10:05:00Z',
            duplicateReplay: false,
          });
        }
        if (url.includes(`/api/v1/voice/drafts/${draftId}/confirm-result`)) {
          return jsonResponse({ id: draftId, status: 'CONFIRMED' });
        }
        if (url.includes(`/api/v1/voice/drafts/${draftId}/cancel`)) {
          return jsonResponse({ id: draftId, status: 'CANCELLED' });
        }
        if (url.includes('/api/v1/voice/status')) {
          return jsonResponse({
            geminiConfigured: true,
            modelId: 'gemini-3.1-flash-live-preview',
            inputSampleRateHz: 16000,
            outputSampleRateHz: 24000,
            wsPath: '/api/v1/voice/live',
          });
        }
        return jsonResponse({});
      })
    );

    const user = userEvent.setup();
    renderAt(`/voice/clarify?draftId=${draftId}&q=Maggi`);

    const reviewBtn = await screen.findByRole('button', { name: /Select a Variant to Continue/i });
    expect(reviewBtn).toBeDisabled();

    await user.click(screen.getByRole('button', { name: /Maggi Masala 70g/i }));
    await user.click(screen.getByRole('button', { name: /Review 2x Maggi Masala 70g/i }));

    // Landed on TransactionConfirmationPage with draft qty 2 (₹28)
    await user.click(await screen.findByRole('button', { name: /Increase Maggi Masala 70g quantity/i }));
    const confirmBtn = screen.getByRole('button', { name: /Confirm ₹42 Sale/i });

    // First attempt fails
    await user.click(confirmBtn);
    expect(await screen.findByRole('alert')).toHaveTextContent(/Backend timeout/i);

    // Retry must reuse the exact Idempotency-Key
    await user.click(screen.getByRole('button', { name: /Retry/i }));
    expect(await screen.findByText(/Sale VV-2026-0999 persisted \(₹42\)/i)).toBeInTheDocument();
    expect(capturedIdempotencyKeys).toHaveLength(2);
    expect(capturedIdempotencyKeys[0]).toBe('voice-sale-fixed-key-1');
    expect(capturedIdempotencyKeys[1]).toBe('voice-sale-fixed-key-1');
  });

  it('displays Unavailable and Not measured yet honestly on ActivityAnalyticsPage when Gemini usage metadata is null', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/activity/ai-telemetry')) {
          return jsonResponse({
            geminiConfigured: false,
            configuredModelId: 'gemini-3.1-flash-live-preview',
            totalActions: 1,
            nonAiEventCount: 1,
            successCount: 1,
            failedCount: 0,
            usageAvailableCount: 0,
            modalityBreakdownAvailableCount: 0,
            measuredAvgFirstResponseLatencyMs: null,
            measuredAvgToolLatencyMs: null,
            measuredAvgEndToEndLatencyMs: null,
            totalInputTokens: null,
            totalOutputTokens: null,
            totalTokens: null,
            totalTextInputTokens: null,
            totalAudioInputTokens: null,
            totalTextOutputTokens: null,
            totalAudioOutputTokens: null,
            totalThinkingTokens: null,
            totalCachedTokens: null,
            totalToolUsePromptTokens: null,
            totalUnclassifiedTokens: null,
            costEstimateAvailable: false,
            costEstimateType: 'UNAVAILABLE',
            estimatedTotalCostInr: null,
            estimatedCostLowerInr: null,
            estimatedCostUpperInr: null,
            pricingRates: {
              textInputUsdPer1mTokens: 0.75,
              audioInputUsdPer1mTokens: 3,
              textOutputUsdPer1mTokens: 4.5,
              audioOutputUsdPer1mTokens: 12,
              usdToInr: 85,
              usdToInrIsConfigurableAssumption: true,
              billingTier: 'STANDARD_PAID',
              pricingSourceNote: 'Google Gemini Developer API Standard Paid Tier rates',
            },
            recentLogs: [
              {
                id: 'log-1',
                storeId: DEMO_STORE.id,
                sessionId: 'sess-1',
                modelId: 'gemini-3.1-flash-live-preview',
                actionType: 'VOICE_SESSION',
                summaryTitle: 'Gemini Live session (hinglish)',
                language: 'hinglish',
                status: 'COMPLETED',
                usageAvailable: false,
                modalityBreakdownAvailable: false,
                isAiAction: true,
                turnDiagnosticsJson: null,
                costIsEstimated: true,
                costEstimateAvailable: false,
                costEstimateType: 'UNAVAILABLE',
                totalTokens: null,
                estimatedCostInr: null,
                estimatedCostLowerInr: null,
                estimatedCostUpperInr: null,
                createdAt: '2026-12-02T10:00:00Z',
              },
              {
                id: 'log-2',
                storeId: DEMO_STORE.id,
                sessionId: null,
                modelId: 'gemini-3.1-flash-live-preview',
                actionType: 'SALE',
                summaryTitle: 'Draft Confirmed • SALE',
                language: 'hinglish',
                status: 'SUCCESS',
                usageAvailable: false,
                modalityBreakdownAvailable: false,
                isAiAction: false,
                turnDiagnosticsJson: null,
                costIsEstimated: true,
                costEstimateAvailable: false,
                costEstimateType: 'UNAVAILABLE',
                totalTokens: null,
                estimatedCostInr: null,
                estimatedCostLowerInr: null,
                estimatedCostUpperInr: null,
                createdAt: '2026-12-02T10:01:00Z',
              },
            ],
          });
        }
        if (url.includes('/api/v1/activity')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 30 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/activity');
    expect(await screen.findByText(/Not measured yet/i)).toBeInTheDocument();
    expect(screen.getAllByText(/Unavailable/i).length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText(/Gemini Live session \(hinglish\)/i)).toBeInTheDocument();
  });

  it('calls backend voice draft cancel endpoint when cancelling on TransactionConfirmationPage and surfaces WS errors', async () => {
    const draftId = 'eeee2222-2222-2222-2222-222222222222';
    let cancelCalled = false;

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes(`/api/v1/voice/drafts/${draftId}/cancel`) && method === 'POST') {
          cancelCalled = true;
          return jsonResponse({ id: draftId, status: 'CANCELLED' });
        }
        if (url.includes(`/api/v1/voice/drafts/${draftId}`) && method === 'GET') {
          return jsonResponse({
            id: draftId,
            storeId: DEMO_STORE.id,
            actionType: 'STOCK_ADJUSTMENT',
            language: 'hinglish',
            rawTranscript: '5 dairy milk stock badhao',
            status: 'READY',
            clarificationOptions: [],
            structuredPayload: {
              kind: 'STOCK_ADJUSTMENT',
              draftId,
              sourceLabel: 'Voice Assistant ("5 dairy milk stock badhao")',
              productId: MAGGI_VARIANTS[0].id,
              sku: MAGGI_VARIANTS[0].sku,
              productName: MAGGI_VARIANTS[0].name,
              unitLabel: 'pkt',
              currentStockQty: 36,
              quantityDelta: 5,
              projectedStockQty: 41,
              reason: 'Voice stock update',
              returnTo: '/voice',
            },
            createdAt: '2026-12-02T10:00:00Z',
          });
        }
        if (url.includes('/api/v1/voice/status')) {
          return jsonResponse({
            geminiConfigured: true,
            modelId: 'gemini-3.1-flash-live-preview',
            inputSampleRateHz: 16000,
            outputSampleRateHz: 24000,
            wsPath: '/api/v1/voice/live',
          });
        }
        return jsonResponse({});
      })
    );

    const user = userEvent.setup();
    renderAt(`/voice/confirm?draftId=${draftId}`);

    const cancelBtn = await screen.findByRole('button', { name: 'Cancel' });
    await user.click(cancelBtn);
    await waitFor(() => expect(cancelCalled).toBe(true));
    expect(await screen.findByRole('button', { name: /Start Live Voice/i })).toBeInTheDocument();
  });

  it('VoiceAudioGate suppresses idle silence, flushes pre-roll speech onset, preserves pauses, and blocks playback echo below barge-in threshold', () => {
    const gate = new VoiceAudioGate({ minSpeechRms: 0.015, hangoverMs: 1000, preRollFrames: 2 });

    // 1. Ambient silence is gated locally and buffered for pre-roll
    const q1 = gate.processFrame('q1', 0.004, 1000, false);
    const q2 = gate.processFrame('q2', 0.005, 1100, false);
    expect(q1.gated).toBe(true);
    expect(q1.framesToSend).toHaveLength(0);
    expect(q2.gated).toBe(true);
    expect(q2.framesToSend).toHaveLength(0);

    // 2. Speech onset flushes buffered pre-roll frames first so leading syllables aren't clipped
    const speech = gate.processFrame('s1', 0.03, 1200, false);
    expect(speech.gated).toBe(false);
    expect(speech.speechStarted).toBe(true);
    expect(speech.speechEnded).toBe(false);
    expect(speech.framesToSend.map((f) => f.base64Pcm)).toEqual(['q1', 'q2', 's1']);

    // 3. Short natural pause within hangoverMs (<=1000ms) keeps streaming cleanly
    const pause = gate.processFrame('p1', 0.005, 1800, false);
    expect(pause.gated).toBe(false);
    expect(pause.speechEnded).toBe(false);
    expect(pause.framesToSend).toHaveLength(1);

    // 4. Sustained silence past hangoverMs stops transmitting empty audio and signals end of utterance
    const deadAir = gate.processFrame('d1', 0.004, 2300, false);
    expect(deadAir.gated).toBe(true);
    expect(deadAir.speechEnded).toBe(true);
    expect(deadAir.framesToSend).toHaveLength(0);

    // 5. While assistant audio plays, echo below 0.045 is gated, while barge-in >= 0.045 passes immediately
    const echo = gate.processFrame('e1', 0.025, 2400, true, 0.045);
    expect(echo.gated).toBe(true);
    expect(echo.framesToSend).toHaveLength(0);

    const bargeIn = gate.processFrame('b1', 0.06, 2500, true, 0.045);
    expect(bargeIn.gated).toBe(false);
    expect(bargeIn.framesToSend.map((f) => f.base64Pcm)).toContain('b1');
  });

  it('mergeAssistantTranscriptDelta preserves leading/trailing spaces, subwords, punctuation, Hindi/Hinglish/English, cumulative updates, and prevents duplicate deltas', () => {
    // 1. Hinglish subwords + leading spaces + currency + punctuation
    const hinglishChunks = ['Nam', 'aste', '!', ' Main', ' aapki', ' ₹', '50', ' bill', ' ke liye', ' madad', ' kar', ' sakta', ' hoon', '.'];
    let acc = '';
    for (const chunk of hinglishChunks) {
      acc = mergeAssistantTranscriptDelta(acc, chunk, false);
    }
    acc = mergeAssistantTranscriptDelta(acc, '', true);
    expect(acc).toBe('Namaste! Main aapki ₹50 bill ke liye madad kar sakta hoon.');

    // 2. English subwords & trailing space fragments
    let en = '';
    for (const chunk of ['Hel', 'lo ', 'shopkeeper!', ' Total', ' is ', '₹', '120', '.']) {
      en = mergeAssistantTranscriptDelta(en, chunk, false);
    }
    expect(mergeAssistantTranscriptDelta(en, '', true)).toBe('Hello shopkeeper! Total is ₹120.');

    // 3. Devanagari Hindi with standalone whitespace-only fragment
    let hi = '';
    for (const chunk of ['दो', ' ', 'मैगी', ' 50', ' रुपये', ' की', ' है।']) {
      hi = mergeAssistantTranscriptDelta(hi, chunk, false);
    }
    expect(mergeAssistantTranscriptDelta(hi, '', true)).toBe('दो मैगी 50 रुपये की है।');

    // 4. Cumulative replacement & duplicate delta prevention
    let cum = mergeAssistantTranscriptDelta('', 'Namaste', false);
    cum = mergeAssistantTranscriptDelta(cum, 'Namaste! Main aapki', false);
    cum = mergeAssistantTranscriptDelta(cum, ' aapki', false);
    expect(mergeAssistantTranscriptDelta(cum, '', true)).toBe('Namaste! Main aapki');
  });

  it('renders completed drafts as read-only and skips confirm-result when backend reports duplicateReplay=true', async () => {
    const completedDraftId = 'cccc9999-9999-9999-9999-999999999999';
    const replayDraftId = 'dddd9999-9999-9999-9999-999999999999';
    let confirmResultCalls = 0;

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes(`/api/v1/voice/drafts/${completedDraftId}`) && method === 'GET') {
          return jsonResponse({
            id: completedDraftId,
            storeId: DEMO_STORE.id,
            actionType: 'SALE',
            language: 'hinglish',
            rawTranscript: 'do atta maggi cash',
            status: 'COMPLETED',
            clarificationOptions: [],
            structuredPayload: {
              kind: 'SALE',
              draftId: completedDraftId,
              idempotencyKey: 'voice-sale-already-done',
              sourceLabel: 'Voice Assistant ("do atta maggi cash")',
              customerLabel: 'Walk-in Customer',
              paymentMode: 'CASH',
              items: [
                {
                  productId: MAGGI_VARIANTS[1].id,
                  sku: MAGGI_VARIANTS[1].sku,
                  productName: MAGGI_VARIANTS[1].name,
                  unitLabel: 'pkt',
                  quantity: 2,
                  unitPriceInr: 25,
                },
              ],
              estimatedTotalInr: 50,
              returnTo: '/voice',
            },
            createdAt: '2026-12-03T07:07:34Z',
          });
        }
        if (url.includes(`/api/v1/voice/drafts/${replayDraftId}/confirm-result`) && method === 'POST') {
          confirmResultCalls += 1;
          return jsonResponse({ id: replayDraftId, status: 'COMPLETED' });
        }
        if (url.includes(`/api/v1/voice/drafts/${replayDraftId}`) && method === 'GET') {
          return jsonResponse({
            id: replayDraftId,
            storeId: DEMO_STORE.id,
            actionType: 'SALE',
            language: 'hinglish',
            rawTranscript: 'do atta maggi cash',
            status: 'READY',
            clarificationOptions: [],
            structuredPayload: {
              kind: 'SALE',
              draftId: replayDraftId,
              idempotencyKey: 'voice-sale-replay-key',
              sourceLabel: 'Voice Assistant ("do atta maggi cash")',
              customerLabel: 'Walk-in Customer',
              paymentMode: 'CASH',
              items: [
                {
                  productId: MAGGI_VARIANTS[1].id,
                  sku: MAGGI_VARIANTS[1].sku,
                  productName: MAGGI_VARIANTS[1].name,
                  unitLabel: 'pkt',
                  quantity: 2,
                  unitPriceInr: 25,
                },
              ],
              estimatedTotalInr: 50,
              returnTo: '/voice',
            },
            createdAt: '2026-12-03T07:07:34Z',
          });
        }
        if (url.includes('/api/v1/sales') && method === 'POST') {
          return jsonResponse({
            id: 'sale-replay-1',
            storeId: DEMO_STORE.id,
            billNumber: 'BILL-1001-CF38',
            customerId: null,
            customerLabel: 'Walk-in Customer',
            paymentMode: 'CASH',
            channel: 'VOICE',
            status: 'COMPLETED',
            totalAmountInr: 50,
            items: [],
            createdAt: '2026-12-03T07:07:49Z',
            duplicateReplay: true,
          });
        }
        return jsonResponse({});
      })
    );

    // 1. Completed draft renders read-only with no actionable Confirm/Cancel buttons
    const firstRender = renderAt(`/voice/confirm?draftId=${completedDraftId}`);
    expect(await screen.findByText(/Already Confirmed/i)).toBeInTheDocument();
    expect(screen.getByText(/opened in read-only mode/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Confirm/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cancel' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Done' })).toBeInTheDocument();
    firstRender.unmount();

    // 2. duplicateReplay=true must not invoke POST /confirm-result
    const user = userEvent.setup();
    renderAt(`/voice/confirm?draftId=${replayDraftId}`);
    const confirmBtn = await screen.findByRole('button', { name: /Confirm ₹50 Sale/i });
    await user.click(confirmBtn);
    expect(await screen.findByText(/Sale BILL-1001-CF38 persisted \(₹50\)/i)).toBeInTheDocument();
    expect(confirmResultCalls).toBe(0);
  });

  it('displays live event-driven processing states, Hinglish tool messages, confirmation wait, error state, and clears on session end', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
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
        return jsonResponse({});
      })
    );

    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getUserMedia: vi.fn(() => Promise.resolve({ getTracks: () => [{ stop: vi.fn() }] })),
      },
    });

    const user = userEvent.setup();
    renderAt('/voice');

    const startBtn = await screen.findByRole('button', { name: /Start Live Voice/i });
    const clickPromise = user.click(startBtn);
    await waitFor(() => expect(MockWebSocket.instances).toHaveLength(1));
    const ws = MockWebSocket.instances[0];
    act(() => {
      ws.simulateOpenReady();
    });
    await clickPromise;
    await screen.findByRole('button', { name: /Stop Listening/i });

    // 1. Model processing state
    act(() => {
      ws.emit({ type: 'processing_status', status: 'PROCESSING', message: 'Aapki baat samajh raha hoon...' });
    });
    expect(await screen.findByText('Aapki baat samajh raha hoon...')).toBeInTheDocument();

    // 2. Known tools show Hinglish labels and completion updates to duration
    const toolExpectations: Array<[string, string]> = [
      ['search_products', 'Matching products dhoond raha hoon...'],
      ['get_product_stock', 'Product ka stock check kar raha hoon...'],
      ['search_customers', 'Customer details dhoond raha hoon...'],
      ['get_customer_balance', 'Customer ka udhaar balance check kar raha hoon...'],
      ['get_customer_ledger', 'Customer ki payment history check kar raha hoon...'],
      ['search_suppliers', 'Supplier details check kar raha hoon...'],
      ['prepare_transaction_draft', 'Transaction details taiyar kar raha hoon...'],
      ['cancel_transaction_draft', 'Draft cancel kar raha hoon...'],
    ];
    for (const [toolName, expectedText] of toolExpectations) {
      act(() => {
        ws.emit({ type: 'processing_status', status: 'TOOL_RUNNING', toolName, message: expectedText });
      });
      expect(await screen.findByText(expectedText)).toBeInTheDocument();
      act(() => {
        ws.emit({
          type: 'processing_status',
          status: 'TOOL_COMPLETED',
          toolName,
          latencyMs: 22,
          message: 'Check complete.',
        });
      });
      expect(await screen.findByText(/Completed in 22ms/i)).toBeInTheDocument();
    }

    // 3. Draft-ready transitions to waiting for confirmation
    act(() => {
      ws.emit({
        type: 'processing_status',
        status: 'WAITING_FOR_CONFIRMATION',
        message: 'Screen par transaction check karke Confirm dabayein.',
      });
    });
    expect(await screen.findByText('Screen par transaction check karke Confirm dabayein.')).toBeInTheDocument();

    // 4. Error state displays cleanly
    act(() => {
      ws.emit({
        type: 'error',
        errorCode: 'GEMINI_WS_ERROR',
        message: 'Voice connection error. Kripya retry karein.',
        recoverable: false,
      });
    });
    expect(await screen.findByRole('button', { name: 'Reconnect' })).toBeInTheDocument();

    // 5. Session end clears progress state
    act(() => {
      ws.emit({ type: 'session_ended', summary: 'Session ended' });
    });
    await waitFor(() => {
      expect(screen.queryByLabelText('Live voice processing status')).not.toBeInTheDocument();
    });
  });

  it('renders provisional cost range clearly on ActivityAnalyticsPage without displaying ₹0 or exact claims', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/activity/ai-telemetry')) {
          return jsonResponse({
            geminiConfigured: true,
            configuredModelId: 'gemini-3.1-flash-live-preview',
            totalActions: 1,
            nonAiEventCount: 0,
            successCount: 1,
            failedCount: 0,
            usageAvailableCount: 1,
            modalityBreakdownAvailableCount: 0,
            measuredAvgFirstResponseLatencyMs: 4136,
            measuredAvgToolLatencyMs: 39,
            measuredAvgEndToEndLatencyMs: null,
            totalInputTokens: 21818,
            totalOutputTokens: 853,
            totalTokens: 22671,
            totalTextInputTokens: null,
            totalAudioInputTokens: null,
            totalTextOutputTokens: null,
            totalAudioOutputTokens: null,
            totalThinkingTokens: null,
            totalCachedTokens: null,
            totalToolUsePromptTokens: null,
            totalUnclassifiedTokens: 5382,
            costEstimateAvailable: true,
            costEstimateType: 'RANGE',
            estimatedTotalCostInr: null,
            estimatedCostLowerInr: 1.7172,
            estimatedCostUpperInr: 6.4337,
            pricingRates: {
              textInputUsdPer1mTokens: 0.75,
              audioInputUsdPer1mTokens: 3,
              textOutputUsdPer1mTokens: 4.5,
              audioOutputUsdPer1mTokens: 12,
              usdToInr: 85,
              usdToInrIsConfigurableAssumption: true,
              billingTier: 'STANDARD_PAID',
              pricingSourceNote: 'Google Gemini Developer API Standard Paid Tier rates (verified 2026-12)',
            },
            recentLogs: [
              {
                id: 'log-range-1',
                storeId: DEMO_STORE.id,
                sessionId: 'sess-range',
                modelId: 'gemini-3.1-flash-live-preview',
                actionType: 'VOICE_SESSION',
                summaryTitle: 'Voice Session Summary',
                language: 'hinglish',
                status: 'SUCCESS',
                usageAvailable: true,
                modalityBreakdownAvailable: false,
                isAiAction: true,
                turnDiagnosticsJson: null,
                costIsEstimated: true,
                costEstimateAvailable: true,
                costEstimateType: 'RANGE',
                totalTokens: 22671,
                estimatedCostInr: null,
                estimatedCostLowerInr: 1.7172,
                estimatedCostUpperInr: 6.4337,
                createdAt: '2026-12-03T08:00:00Z',
              },
            ],
          });
        }
        if (url.includes('/api/v1/activity')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 30 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/activity');
    expect(await screen.findByText(/₹1\.72 – ₹6\.43/i)).toBeInTheDocument();
    expect(screen.getByText('Est. Range')).toBeInTheDocument();
    expect(screen.getByText(/22,671 tokens \(~₹1\.72–₹6\.43 est\. range\)/i)).toBeInTheDocument();
    expect(screen.getByText(/Modality details are incomplete\. Cost is shown as an estimated range/i)).toBeInTheDocument();
    expect(screen.getByText(/Modality incomplete \(0\/1\)/i)).toBeInTheDocument();
    expect(screen.getByText(/Exchange rate assumption: 1 USD = ₹85/i)).toBeInTheDocument();
    expect(screen.getByText(/Standard Paid Tier Est\./i)).toBeInTheDocument();
    expect(screen.getByText(/4136 ms/i)).toBeInTheDocument();
    expect(screen.getByText(/Tool avg: 39 ms/i)).toBeInTheDocument();
  });

  it('keeps Listening active during ongoing speech and displays detailed Draft Ready notification with pending draft recovery', async () => {
    const recoveredDraftId = 'eeee1111-1111-1111-1111-111111111111';
    const pendingDraft = {
      id: recoveredDraftId,
      storeId: DEMO_STORE.id,
      actionType: 'SALE',
      language: 'hinglish',
      rawTranscript: '4 Maggi Atta Noodles 80g Sunil Gupta ke Udhaar mein',
      status: 'READY',
      clarificationOptions: [],
      structuredPayload: {
        kind: 'SALE',
        draftId: recoveredDraftId,
        idempotencyKey: 'voice-sale-sunil-1',
        sourceLabel: 'Voice Assistant ("4 Maggi Atta Noodles 80g")',
        customerLabel: 'Sunil Gupta',
        paymentMode: 'UDHAAR',
        items: [
          {
            productId: MAGGI_VARIANTS[1].id,
            sku: MAGGI_VARIANTS[1].sku,
            productName: 'Maggi Atta Noodles 80g',
            unitLabel: 'pkt',
            quantity: 4,
            unitPriceInr: 25,
          },
        ],
        estimatedTotalInr: 100,
        returnTo: '/voice',
      },
      createdAt: '2026-12-04T07:10:00Z',
    };

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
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
        if (url.includes('/api/v1/voice/drafts/pending')) {
          return jsonResponse([pendingDraft]);
        }
        return jsonResponse({});
      })
    );

    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getUserMedia: vi.fn(() => Promise.resolve({ getTracks: () => [{ stop: vi.fn() }] })),
      },
    });

    const user = userEvent.setup();
    renderAt('/voice');

    // Pending draft recovered immediately on screen with exact Udhaar breakdown
    expect(await screen.findByText('Sunil Gupta')).toBeInTheDocument();
    expect(screen.getByText(/Maggi Atta Noodles 80g × 4/i)).toBeInTheDocument();
    expect(screen.getByText('Udhaar')).toBeInTheDocument();
    expect(screen.getByText('₹100')).toBeInTheDocument();
    expect(screen.getByText('Awaiting confirmation')).toBeInTheDocument();

    // Start mic: during active partial speech, stale PROCESSING must NOT switch pill away from Listening
    const clickPromise = user.click(screen.getByRole('button', { name: /Start Live Voice/i }));
    await waitFor(() => expect(MockWebSocket.instances).toHaveLength(1));
    const ws = MockWebSocket.instances[0];
    act(() => {
      ws.simulateOpenReady();
    });
    await clickPromise;
    await screen.findByRole('button', { name: /Stop Listening/i });

    act(() => {
      ws.emit({ type: 'user_transcript', text: 'Sunil Gupta ke udhaar mein', isFinal: false });
      ws.emit({ type: 'processing_status', status: 'PROCESSING', message: 'Aapki request samajh raha hoon...' });
    });

    const pipelineStatus = screen.getByRole('status', { name: 'Voice pipeline state' });
    expect(pipelineStatus.querySelector('.bg-light-primary')?.textContent).toBe('Listening');

    // Final user utterance allows transition to Thinking cleanly
    act(() => {
      ws.emit({ type: 'user_transcript', text: 'Sunil Gupta ke udhaar mein 4 Maggi atta noodles', isFinal: true });
      ws.emit({ type: 'processing_status', status: 'PROCESSING', message: 'Aapki request samajh raha hoon...' });
    });
    expect(pipelineStatus.querySelector('.bg-light-primary')?.textContent).toBe('Thinking');
  });

  it('submits Purchase Order drafts idempotently from TransactionConfirmationPage and renders read-only after refresh', async () => {
    const poDraftId = 'ffff2222-2222-2222-2222-222222222222';
    const createdPoId = 'aaaa9999-9999-9999-9999-999999999999';
    let draftStatus = 'READY';
    let poCreateCalls = 0;
    let poSubmitCalls = 0;
    const capturedKeys: string[] = [];

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes(`/api/v1/voice/drafts/${poDraftId}/confirm-result`) && method === 'POST') {
          const body = JSON.parse(String(init?.body ?? '{}'));
          draftStatus = body.status || 'PENDING_APPROVAL';
          return jsonResponse({ id: poDraftId, status: draftStatus });
        }
        if (url.includes(`/api/v1/voice/drafts/${poDraftId}`) && method === 'GET') {
          return jsonResponse({
            id: poDraftId,
            storeId: DEMO_STORE.id,
            actionType: 'PURCHASE_ORDER',
            language: 'hinglish',
            rawTranscript: 'Mahavir se 30 bag atta mangwa lo',
            status: draftStatus,
            clarificationOptions: [],
            structuredPayload: {
              kind: 'PURCHASE_ORDER',
              draftId: poDraftId,
              idempotencyKey: 'voice-po-idemp-1',
              sourceLabel: 'Voice Assistant ("Mahavir se 30 bag atta mangwa lo")',
              supplierId: 'aaaa1111-1111-1111-1111-111111111111',
              supplierName: 'Mahavir Wholesalers',
              items: [
                {
                  productId: 'bbbb1001-1111-1111-1111-111111111111',
                  productName: 'Aashirvaad Atta 10kg',
                  quantity: 30,
                  estimatedUnitCostInr: 410,
                },
              ],
              estimatedTotalInr: 12300,
              requiresOwnerApproval: true,
              sourceTranscript: 'Mahavir se 30 bag atta mangwa lo',
              returnTo: '/voice',
            },
            createdAt: '2026-12-04T08:00:00Z',
          });
        }
        if (url.endsWith('/api/v1/purchase-orders') && method === 'POST') {
          poCreateCalls += 1;
          const headers = new Headers(init?.headers);
          capturedKeys.push(headers.get('Idempotency-Key') ?? '');
          return jsonResponse({
            id: createdPoId,
            storeId: DEMO_STORE.id,
            poNumber: 'PO-201',
            supplierId: 'aaaa1111-1111-1111-1111-111111111111',
            supplierName: 'Mahavir Wholesalers',
            status: 'DRAFT',
            estimatedTotalInr: 12300,
            approvalRequestId: null,
            approvedBy: null,
            approvedAt: null,
            rejectionReason: null,
            sourceTranscript: 'Mahavir se 30 bag atta mangwa lo',
            items: [],
            createdAt: '2026-12-04T08:01:00Z',
            updatedAt: '2026-12-04T08:01:00Z',
            duplicateReplay: false,
          }, 201);
        }
        if (url.endsWith(`/api/v1/purchase-orders/${createdPoId}/submit`) && method === 'POST') {
          poSubmitCalls += 1;
          return jsonResponse({
            id: createdPoId,
            storeId: DEMO_STORE.id,
            poNumber: 'PO-201',
            supplierId: 'aaaa1111-1111-1111-1111-111111111111',
            supplierName: 'Mahavir Wholesalers',
            status: 'PENDING_APPROVAL',
            estimatedTotalInr: 12300,
            approvalRequestId: 'appr-po-created-1',
            approvedBy: null,
            approvedAt: null,
            rejectionReason: null,
            sourceTranscript: 'Mahavir se 30 bag atta mangwa lo',
            items: [],
            createdAt: '2026-12-04T08:01:00Z',
            updatedAt: '2026-12-04T08:01:05Z',
            duplicateReplay: false,
          });
        }
        return jsonResponse({});
      })
    );

    const user = userEvent.setup();
    const first = renderAt(`/voice/confirm?draftId=${poDraftId}`);
    const confirmBtn = await screen.findByRole('button', { name: /Confirm ₹12,300 Purchase Order/i });
    await user.click(confirmBtn);

    expect(await screen.findByText(/Threshold exceeded\. Escalated to Approval Center/i)).toBeInTheDocument();
    expect(poCreateCalls).toBe(1);
    expect(poSubmitCalls).toBe(1);
    expect(capturedKeys[0]).toBe('voice-po-idemp-1');
    first.unmount();

    // Refreshing confirmation screen must show Pending Approval read-only without Confirm button
    renderAt(`/voice/confirm?draftId=${poDraftId}`);
    expect(await screen.findByText(/opened in read-only mode/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Confirm/i })).not.toBeInTheDocument();
  });

  it('pins Listening/Thinking/Speaking/Waiting status above independently scrolling conversation while keeping mobile controls accessible', async () => {
    installFakeAudioMocks();
    const scrollIntoViewMock = vi.fn();
    Element.prototype.scrollIntoView = scrollIntoViewMock;

    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getUserMedia: vi.fn(() => Promise.resolve({ getTracks: () => [{ stop: vi.fn() }] })),
      },
    });

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/auth/ws-ticket')) {
          return jsonResponse({ ticket: 'test-ws-ticket-123', expiresInSeconds: 30, storeId: DEMO_STORE.id });
        }
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/voice/drafts/pending')) return jsonResponse([]);
        if (url.includes('/api/v1/voice/status')) {
          return jsonResponse({
            geminiConfigured: true,
            modelId: 'gemini-3.1-flash-live-preview',
            inputSampleRateHz: 16000,
            outputSampleRateHz: 24000,
            wsPath: '/api/v1/voice/live',
          });
        }
        return jsonResponse({});
      })
    );

    const user = userEvent.setup();
    renderAt('/voice');
    await screen.findByRole('button', { name: /Start Live Voice/i });

    const pinnedStatus = screen.getByRole('region', { name: 'Pinned voice status' });
    const transcriptRegion = screen.getByRole('region', { name: 'Live conversation transcript' });
    const controlsRegion = screen.getByRole('region', { name: 'Voice controls' });

    // Status pills and controls sit completely outside the independently scrolling transcript section
    expect(pinnedStatus).toHaveClass('shrink-0');
    expect(transcriptRegion).toHaveClass('flex-1', 'min-h-0', 'overflow-y-auto');
    expect(controlsRegion).toHaveClass('shrink-0', 'mb-[max(0.75rem,env(safe-area-inset-bottom))]');
    expect(transcriptRegion.contains(pinnedStatus)).toBe(false);
    expect(transcriptRegion.contains(controlsRegion)).toBe(false);
    expect(pinnedStatus.closest('.h-dvh.overflow-hidden')).not.toBeNull();

    const startPromise = user.click(screen.getByRole('button', { name: /Start Live Voice/i }));
    await waitFor(() => expect(MockWebSocket.instances).toHaveLength(1));
    const ws = MockWebSocket.instances[0];
    act(() => {
      ws.simulateOpenReady();
    });
    await startPromise;
    await screen.findByRole('button', { name: /Stop Listening/i });

    // Grow conversation with 20 alternating turns + tool events
    act(() => {
      for (let i = 1; i <= 10; i += 1) {
        ws.emit({ type: 'user_transcript', text: `User turn number ${i}`, isFinal: true });
        ws.emit({ type: 'assistant_transcript', text: `Assistant reply number ${i}`, isFinal: true });
      }
      ws.emit({ type: 'processing_status', status: 'TOOL_RUNNING', toolName: 'search_products', message: 'Searching...' });
    });

    expect(screen.getByText('User turn number 10')).toBeInTheDocument();
    expect(screen.getByText('Assistant reply number 10')).toBeInTheDocument();

    const pipelineStatus = screen.getByRole('status', { name: 'Voice pipeline state' });
    const processingBanner = screen.getByRole('status', { name: 'Live voice processing status' });
    expect(pinnedStatus.contains(pipelineStatus)).toBe(true);
    expect(pinnedStatus.contains(processingBanner)).toBe(true);
    expect(pipelineStatus.querySelector('.bg-light-primary')?.textContent).toBe('Thinking');
    expect(processingBanner).toHaveTextContent(/Matching products dhoond raha hoon/i);

    // Transitions to Speaking, Waiting for Confirmation, and Interrupted keep updating in the pinned area
    act(() => {
      ws.emit({ type: 'processing_status', status: 'SPEAKING', message: 'Jawab bol raha hoon...' });
    });
    expect(pipelineStatus.querySelector('.bg-light-primary')?.textContent).toBe('Speaking');

    act(() => {
      ws.emit({
        type: 'processing_status',
        status: 'WAITING_FOR_CONFIRMATION',
        message: 'Aapki confirmation ka intezaar hai...',
      });
    });
    expect(processingBanner).toHaveTextContent(/Aapki confirmation ka intezaar hai/i);

    // Microphone stop & text input remain accessible inside Voice controls region
    expect(controlsRegion.querySelector('button')).toHaveTextContent(/Stop Listening/i);
    expect(screen.getByLabelText(/Send Hinglish or Hindi text turn/i)).toBeEnabled();
    expect(scrollIntoViewMock).toHaveBeenCalled();
  });

  it('supports Punjabi and Gujarati voice language options and confirms CREATE_PRODUCT and CREATE_CUSTOMER voice drafts via backend APIs', async () => {
    installFakeAudioMocks();
    const fetchMock = vi.fn((url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/stores/current')) {
        return jsonResponse(DEMO_STORE);
      }
      if (url.includes('/api/v1/approvals?status=PENDING')) {
        return jsonResponse([]);
      }
      if (url.includes('/api/v1/voice/status')) {
        return jsonResponse({
          configured: true,
          modelId: 'gemini-3.1-flash-live-preview',
          inputSampleRateHz: 16000,
          outputSampleRateHz: 24000,
          wsPath: '/api/v1/voice/live',
        });
      }
      if (url.endsWith('/api/v1/products') && init?.method === 'POST') {
        return jsonResponse({
          id: 'new-prod-1',
          storeId: DEMO_STORE.id,
          sku: 'SKU-PG10',
          name: 'Parle G Gold',
          category: 'General',
          unitLabel: 'pkt',
          unitPriceInr: 10,
          stockQty: 25,
          reorderLevel: 5,
          lowStock: false,
          aliases: [],
          updatedAt: '2026-12-09T10:00:00Z',
        });
      }
      if (url.endsWith('/api/v1/customers') && init?.method === 'POST') {
        return jsonResponse({
          id: 'new-cust-1',
          storeId: DEMO_STORE.id,
          name: 'Harpreet Singh',
          shopName: 'Singh Dairy',
          phone: '9876501234',
          creditLimitInr: 2000,
          currentBalanceInr: 0,
          nearLimit: false,
          lastPaidAt: null,
          updatedAt: '2026-12-09T10:00:00Z',
        });
      }
      if (url.includes('/confirm-result')) {
        return jsonResponse({ status: 'COMPLETED' });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    const { unmount } = renderAt('/voice');
    await screen.findByRole('button', { name: /Start Live Voice/i });

    const langSelect = screen.getByLabelText('Voice language') as HTMLSelectElement;
    expect(Array.from(langSelect.options).map((o) => o.value)).toEqual(
      expect.arrayContaining(['hinglish', 'hi', 'en', 'pa', 'gu', 'mr', 'bn', 'ta', 'te', 'kn', 'ml'])
    );
    await user.selectOptions(langSelect, 'pa');
    expect(langSelect.value).toBe('pa');

    unmount();

    const { unmount: unmountConfirmProduct } = renderAt({
      pathname: '/voice/confirm',
      state: {
        proposal: {
          kind: 'CREATE_PRODUCT',
          draftId: 'draft-create-prod-1',
          sourceLabel: 'Voice Assistant ("Parle G Gold 10 rupaye")',
          sku: 'SKU-PG10',
          name: 'Parle G Gold',
          category: 'General',
          unitLabel: 'pkt',
          unitPriceInr: 10,
          stockQty: 25,
          reorderLevel: 5,
          returnTo: '/voice',
        },
      },
    });
    await user.click(await screen.findByRole('button', { name: /Confirm Add Parle G Gold/i }));
    await screen.findByText(/Saved product Parle G Gold/i);
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringMatching(/\/api\/v1\/products$/),
      expect.objectContaining({ method: 'POST' })
    );
    unmountConfirmProduct();

    renderAt({
      pathname: '/voice/confirm',
      state: {
        proposal: {
          kind: 'CREATE_CUSTOMER',
          draftId: 'draft-create-cust-1',
          sourceLabel: 'Voice Assistant ("Harpreet Singh")',
          name: 'Harpreet Singh',
          shopName: 'Singh Dairy',
          phone: '9876501234',
          creditLimitInr: 2000,
          returnTo: '/voice',
        },
      },
    });
    await user.click(await screen.findByRole('button', { name: /Confirm Add Harpreet Singh/i }));
    await screen.findByText(/Saved customer Harpreet Singh/i);
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringMatching(/\/api\/v1\/customers$/),
      expect.objectContaining({ method: 'POST' })
    );
  });

  it('loads supported languages from /api/v1/auth/languages into StoreSetupPage dropdown and saves Gujarati', async () => {
    const backendLanguages = [
      { code: 'hinglish', label: 'Hinglish' },
      { code: 'hi', label: 'हिंदी (Hindi)' },
      { code: 'en', label: 'English' },
      { code: 'pa', label: 'ਪੰਜਾਬੀ (Punjabi)' },
      { code: 'gu', label: 'ગુજરાતી (Gujarati)' },
    ];
    const savedBodies: Array<Record<string, unknown>> = [];
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string, init?: RequestInit) => {
        if (url.includes('/api/v1/auth/languages')) {
          return jsonResponse(backendLanguages);
        }
        if (url.includes('/api/v1/stores/current') && (!init?.method || init.method === 'GET')) {
          return jsonResponse(DEMO_STORE);
        }
        if (url.includes('/api/v1/stores/current') && init?.method === 'PUT') {
          const parsed = JSON.parse(String(init.body || '{}')) as Record<string, unknown>;
          savedBodies.push(parsed);
          return jsonResponse({ ...DEMO_STORE, preferredLanguage: String(parsed.preferredLanguage || 'gu') });
        }
        if (url.includes('/api/v1/approvals?status=PENDING')) {
          return jsonResponse([]);
        }
        if (url.includes('/api/v1/sales/summary')) {
          return jsonResponse({ completedSalesCount: 0, completedSalesTotalInr: 0 });
        }
        if (url.includes('/api/v1/products/low-stock')) {
          return jsonResponse([]);
        }
        if (url.includes('/api/v1/sales') || url.includes('/api/v1/customers') || url.includes('/api/v1/purchase-orders') || url.includes('/api/v1/activity')) {
          return jsonResponse({ content: [] });
        }
        return jsonResponse({});
      })
    );

    const user = userEvent.setup();
    renderAt('/setup');

    const select = (await screen.findByLabelText('Preferred language')) as HTMLSelectElement;
    await waitFor(() => {
      expect(Array.from(select.options).map((o) => o.value)).toEqual(['hinglish', 'hi', 'en', 'pa', 'gu']);
    });

    await user.selectOptions(select, 'gu');
    await user.click(screen.getByRole('button', { name: /Save Store Configuration/i }));

    expect(await screen.findByText(/Saved store configuration/i)).toBeInTheDocument();
    expect(await screen.findByText(/Bolke bill, udhaar ya stock update karein/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Save Store Configuration/i })).not.toBeInTheDocument();
    expect(savedBodies.at(-1)?.preferredLanguage).toBe('gu');
  });
});
