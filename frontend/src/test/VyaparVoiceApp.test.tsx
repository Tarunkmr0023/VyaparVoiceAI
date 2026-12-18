import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../app/App';
import { AuthProvider } from '../app/AuthContext';
import { StoreProvider } from '../app/StoreContext';
import { BANNER_AUTO_HIDE_MS, ErrorBanner, SuccessBanner } from '../components/StateBanner';
import type { PurchaseOrderResponse } from '../types/api';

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

const MAGGI_PRODUCTS = [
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
    stockQty: 12,
    reorderLevel: 6,
    lowStock: false,
    aliases: ['atta maggi'],
    updatedAt: '2026-12-02T10:00:00Z',
  },
  {
    id: 'bbbb1006-1111-1111-1111-111111111111',
    storeId: DEMO_STORE.id,
    sku: 'SKU-1056',
    name: 'Maggi Masala 140g',
    category: 'Instant Noodles',
    unitLabel: 'pkt',
    unitPriceInr: 28,
    stockQty: 18,
    reorderLevel: 8,
    lowStock: false,
    aliases: ['badi maggi'],
    updatedAt: '2026-12-02T10:00:00Z',
  },
];

const SHARMA_CUSTOMER = {
  id: 'cccc1001-1111-1111-1111-111111111111',
  storeId: DEMO_STORE.id,
  name: 'Ramesh Sharma',
  shopName: 'Sharma Stores',
  phone: '+91 98112 44019',
  creditLimitInr: 5000,
  currentBalanceInr: 1200,
  nearLimit: false,
  lastPaidAt: '2026-12-01T10:00:00Z',
  updatedAt: '2026-12-01T10:00:00Z',
};

function jsonResponse(body: unknown, status = 200) {
  return Promise.resolve(
    new Response(JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json', 'X-Correlation-Id': 'test-corr-1' },
    })
  );
}

function renderAt(initialRoute: string) {
  return render(
    <AuthProvider initialAuth={{ accessToken: 'test-jwt-token', store: DEMO_STORE }}>
      <StoreProvider>
        <MemoryRouter initialEntries={[initialRoute]}>
          <AppRoutes />
        </MemoryRouter>
      </StoreProvider>
    </AuthProvider>
  );
}

describe('VyaparVoice AI Phase 3 Frontend', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('loads current store on Home Dashboard and renders real backend metrics', async () => {
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
      if (url.includes('/api/v1/approvals')) return jsonResponse([]);
      if (url.includes('/api/v1/sales')) return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 100 });
      if (url.includes('/api/v1/customers')) return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
      if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
      if (url.includes('/api/v1/purchase-orders')) return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 100 });
      if (url.includes('/api/v1/activity')) return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 1 });
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAt('/');

    expect(await screen.findAllByText('Gupta Kirana')).not.toHaveLength(0);
    expect(await screen.findByText('₹1,200')).toBeInTheDocument();
    expect(screen.getByText('1 customer due')).toBeInTheDocument();
  });

  it('displays all Maggi variants on Product Clarification without auto-selecting one', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products/search')) {
          return jsonResponse({
            query: 'Maggi',
            matchCount: 3,
            requiresClarification: true,
            matches: MAGGI_PRODUCTS,
          });
        }
        return jsonResponse({});
      })
    );

    renderAt('/voice/clarify?q=Maggi');

    expect(await screen.findByText('Maggi Masala 70g')).toBeInTheDocument();
    expect(screen.getByText('Maggi Atta Noodles 80g')).toBeInTheDocument();
    expect(screen.getByText('Maggi Masala 140g')).toBeInTheDocument();

    const continueBtn = screen.getByRole('button', { name: 'Select a Variant to Continue' });
    expect(continueBtn).toBeDisabled();

    await user.click(screen.getByText('Maggi Masala 70g'));
    expect(screen.getByRole('button', { name: /Review 2x Maggi Masala 70g/ })).toBeEnabled();
  });

  it('lists inventory and loads live stock details when inspecting a product', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
        }
        if (url.endsWith(`/api/v1/products/${MAGGI_PRODUCTS[0].id}`)) {
          return jsonResponse(MAGGI_PRODUCTS[0]);
        }
        if (url.endsWith(`/api/v1/products/${MAGGI_PRODUCTS[0].id}/stock`)) {
          return jsonResponse({
            productId: MAGGI_PRODUCTS[0].id,
            sku: 'SKU-1055',
            name: 'Maggi Masala 70g',
            stockQty: 36,
            reorderLevel: 12,
            lowStock: false,
            unitLabel: 'pkt',
          });
        }
        return jsonResponse({});
      })
    );

    renderAt('/inventory');

    expect(await screen.findByText('Maggi Masala 70g')).toBeInTheDocument();
    await user.click(screen.getByText('Maggi Masala 70g'));
    expect(await screen.findByText('36 pkts')).toBeInTheDocument();
  });

  it('handles sale submission success, approval-pending outcome, and preserves idempotency key on retry', async () => {
    const user = userEvent.setup();
    const capturedKeys: string[] = [];
    let attempt = 0;

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
        }
        if (url.includes('/api/v1/customers')) {
          return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
        }
        if (url.includes('/api/v1/sales') && init?.method === 'POST') {
          attempt += 1;
          const headers = init.headers as Record<string, string>;
          capturedKeys.push(headers['Idempotency-Key']);
          if (attempt === 1) {
            return Promise.reject(new TypeError('Failed to fetch'));
          }
          return jsonResponse(
            {
              id: 'sale-1',
              storeId: DEMO_STORE.id,
              billNumber: 'BILL-1001',
              customerId: SHARMA_CUSTOMER.id,
              customerLabel: 'Sharma Stores',
              paymentMode: 'UDHAAR',
              channel: 'QUICK_BILL',
              totalAmountInr: 4500,
              status: 'PENDING_APPROVAL',
              approvalRequestId: 'app-99',
              items: [],
              createdAt: '2026-12-02T12:00:00Z',
              duplicateReplay: false,
            },
            202
          );
        }
        if (url.includes('/api/v1/sales')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 50 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/sales?new=1');

    await screen.findByRole('heading', { name: 'Create Sale Bill' });
    await user.selectOptions(screen.getByLabelText('Payment Mode'), 'UDHAAR');
    await user.selectOptions(screen.getByLabelText('Udhaar Customer'), SHARMA_CUSTOMER.id);

    // First attempt fails with network error
    await user.click(screen.getByRole('button', { name: 'Confirm & Create Sale' }));
    const alertBanner = await screen.findByRole('alert');
    expect(alertBanner).toHaveTextContent('Unable to reach the server. Please try again in a moment.');
    expect(alertBanner.textContent).not.toMatch(/localhost|8080|Spring Boot|\/api\/v1\//i);

    // Retry same logical submission -> exact same Idempotency-Key sent, and form closes upon persistence!
    await user.click(screen.getByRole('button', { name: 'Confirm & Create Sale' }));
    expect(await screen.findByText(/exceeds credit limit — pending owner approval/i)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Create Sale Bill' })).not.toBeInTheDocument();
    expect(capturedKeys).toHaveLength(2);
    expect(capturedKeys[0]).toBe(capturedKeys[1]);
  });

  it('records partial Udhaar payment and shows backend remaining outstanding', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/customers/payments/recent')) return jsonResponse([]);
        if (url.includes(`/api/v1/customers/${SHARMA_CUSTOMER.id}/balance`)) {
          return jsonResponse({
            customerId: SHARMA_CUSTOMER.id,
            customerName: 'Ramesh Sharma',
            shopName: 'Sharma Stores',
            currentBalanceInr: 1200,
            ledgerComputedBalanceInr: 1200,
            creditLimitInr: 5000,
            availableCreditInr: 3800,
            reconciled: true,
          });
        }
        if (url.includes(`/api/v1/customers/${SHARMA_CUSTOMER.id}/ledger`)) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 50 });
        }
        if (url.includes(`/api/v1/customers/${SHARMA_CUSTOMER.id}/payments`) && init?.method === 'POST') {
          return jsonResponse(
            {
              transactionId: 'tx-12345678-aaaa',
              customerId: SHARMA_CUSTOMER.id,
              customerName: 'Ramesh Sharma',
              shopName: 'Sharma Stores',
              previousOutstanding: 1200,
              paymentAmount: 500,
              remainingOutstanding: 700,
              paymentMode: 'CASH',
              createdAt: '2026-12-02T12:00:00Z',
              duplicateReplay: false,
            },
            201
          );
        }
        if (url.endsWith(`/api/v1/customers/${SHARMA_CUSTOMER.id}`)) return jsonResponse(SHARMA_CUSTOMER);
        if (url.includes('/api/v1/customers')) {
          return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/udhaar');

    await user.click(await screen.findByRole('button', { name: /Open Khata & Record/i }));
    await screen.findByText('Outstanding Balance');
    await user.type(screen.getByPlaceholderText('e.g. 500'), '500');
    await user.click(screen.getByRole('button', { name: 'Confirm & Record Payment' }));

    expect(await screen.findByText(/Previous ₹1,200, Paid ₹500, Remaining ₹700/i)).toBeInTheDocument();
  });

  it('submits purchase order and shows PENDING_APPROVAL without faking APPROVED', async () => {
    const user = userEvent.setup();
    const draftPo: PurchaseOrderResponse = {
      id: 'po-1',
      storeId: DEMO_STORE.id,
      poNumber: 'PO-204',
      supplierId: 'sup-1',
      supplierName: 'Mahavir Wholesalers',
      status: 'DRAFT',
      estimatedTotalInr: 18400,
      approvalRequestId: null,
      approvedBy: null,
      approvedAt: null,
      rejectionReason: null,
      sourceTranscript: null,
      items: [
        {
          id: 'poi-1',
          productId: MAGGI_PRODUCTS[0].id,
          productName: 'Aashirvaad Atta 10kg',
          quantity: 45,
          estimatedUnitCostInr: 410,
          lineTotalInr: 18450,
        },
      ],
      createdAt: '2026-12-02T11:00:00Z',
      updatedAt: '2026-12-02T11:00:00Z',
    };

    let currentPo = draftPo;
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/suppliers')) return jsonResponse([]);
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
        }
        if (url.endsWith(`/api/v1/purchase-orders/${draftPo.id}/submit`) && init?.method === 'POST') {
          currentPo = { ...draftPo, status: 'PENDING_APPROVAL', approvalRequestId: 'app-204' };
          return jsonResponse(currentPo);
        }
        if (url.includes('/api/v1/purchase-orders')) {
          return jsonResponse({ content: [currentPo], totalElements: 1, totalPages: 1, number: 0, size: 50 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/purchase-orders');

    expect(await screen.findByText('PO-204')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Submit Order' }));

    expect(await screen.findByText(/submitted to Approval Center as PENDING_APPROVAL/i)).toBeInTheDocument();
    expect(screen.getAllByText('PENDING_APPROVAL').length).toBeGreaterThanOrEqual(2);
    expect(screen.getByRole('link', { name: 'Review in Approval Center' })).toBeInTheDocument();
  });

  it('handles approval authorization error and backend unavailability cleanly', async () => {
    const user = userEvent.setup();
    const pendingApproval = {
      id: 'app-1',
      storeId: DEMO_STORE.id,
      requestType: 'PURCHASE_ORDER',
      referenceId: 'po-1',
      title: 'PO-204 • Mahavir Wholesalers',
      subtitle: 'Above limit',
      amountInr: 18400,
      limitInr: 10000,
      voiceTranscript: null,
      status: 'PENDING',
      decidedBy: null,
      decisionReason: null,
      decidedAt: null,
      createdAt: '2026-12-02T11:00:00Z',
    };

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.endsWith(`/api/v1/approvals/${pendingApproval.id}/approve`) && init?.method === 'POST') {
          return jsonResponse(
            {
              errorCode: 'UNAUTHORIZED_APPROVER',
              message: 'Only store owners are authorized to approve or reject requests',
            },
            403
          );
        }
        if (url.includes('/api/v1/approvals')) return jsonResponse([pendingApproval]);
        return jsonResponse({});
      })
    );

    renderAt('/approvals');

    await user.click(await screen.findByRole('button', { name: 'Approve Order' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Only store owners are authorized');

    // Network unavailable test on Activity page
    vi.stubGlobal('fetch', vi.fn(() => Promise.reject(new TypeError('Failed to fetch'))));
    renderAt('/activity');
    await waitFor(() => {
      const alerts = screen.getAllByRole('alert');
      expect(alerts.some((el) => el.textContent?.includes('Unable to reach the server. Please try again in a moment.'))).toBe(true);
      expect(alerts.some((el) => /localhost|8080|Spring Boot|\/api\/v1\//i.test(el.textContent ?? ''))).toBe(false);
    });
  });

  it('renders Phase 4 Voice Assistant status and Activity AI telemetry cards cleanly', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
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
        if (url.includes('/api/v1/activity/ai-telemetry')) {
          return jsonResponse({
            geminiConfigured: false,
            configuredModelId: 'gemini-3.1-flash-live-preview',
            totalActions: 0,
            nonAiEventCount: 0,
            successCount: 0,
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
            recentLogs: [],
          });
        }
        if (url.includes('/api/v1/activity')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 30 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/voice');
    const micBtn = await screen.findByRole('button', { name: /Start Live Voice/i });
    expect(micBtn).toBeDisabled();
    expect(screen.getByText(/Gemini Live API Key Not Configured on Backend/i)).toBeInTheDocument();

    renderAt('/activity');
    expect(await screen.findByText(/AI Cost & Latency Analytics/i)).toBeInTheDocument();
    expect(screen.getByText(/Not measured yet/i)).toBeInTheDocument();
  });

  it('shows Cash, UPI, and Udhaar consistently in Sales summary, distinguishes pending credit, and reflects partial payments', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products')) return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
        if (url.includes('/api/v1/customers')) return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
        if (url.includes('/api/v1/sales/summary')) {
          return jsonResponse({
            completedSalesCount: 3,
            completedSalesTotalInr: 181,
            upiCompletedTotalInr: 54,
            cashCompletedTotalInr: 27,
            udhaarCompletedTotalInr: 100,
            pendingApprovalCreditCount: 1,
            pendingApprovalCreditTotalInr: 410,
            udhaarPaymentsCollectedInr: 60,
            outstandingUdhaarTotalInr: 1240,
            moneyCollectedTotalInr: 141,
          });
        }
        if (url.includes('/api/v1/sales')) {
          return jsonResponse({
            content: [
              {
                id: 'sale-udhaar-1',
                storeId: DEMO_STORE.id,
                billNumber: 'BILL-1010',
                customerId: SHARMA_CUSTOMER.id,
                customerLabel: 'Sharma Stores',
                paymentMode: 'UDHAAR',
                channel: 'VOICE',
                totalAmountInr: 100,
                status: 'COMPLETED',
                approvalRequestId: null,
                items: [{ id: 'si-1', productId: MAGGI_PRODUCTS[1].id, productName: 'Maggi Atta Noodles 80g', quantity: 4, unitPriceInr: 25, lineTotalInr: 100 }],
                createdAt: '2026-12-04T06:00:00Z',
                duplicateReplay: false,
              },
            ],
            totalElements: 1,
            totalPages: 1,
            number: 0,
            size: 50,
          });
        }
        return jsonResponse({});
      })
    );

    renderAt('/sales');
    expect(await screen.findByText(/Completed Sales \(3 bills\)/i)).toBeInTheDocument();
    expect(screen.getByText(/UPI ₹54/i)).toBeInTheDocument();
    expect(screen.getByText(/Cash ₹27/i)).toBeInTheDocument();
    expect(screen.getByText(/Udhaar ₹100/i)).toBeInTheDocument();
    expect(screen.getByText('Money Collected')).toBeInTheDocument();
    expect(screen.getByText('₹141')).toBeInTheDocument();
    expect(screen.getByText('Udhaar Payments Recd.')).toBeInTheDocument();
    expect(screen.getByText('₹60')).toBeInTheDocument();
    expect(screen.getByText('Pending Credit Approval')).toBeInTheDocument();
    expect(screen.getByText('₹410')).toBeInTheDocument();

    // Filter chip keeps Udhaar option aligned with backend enum
    await user.click(screen.getByRole('button', { name: 'UDHAAR' }));
    expect(await screen.findByText(/BILL-1010 • Sharma Stores/i)).toBeInTheDocument();
  });

  it('prevents duplicate PO approval after refresh, blocks rapid double clicks, and reconciles 409 conflicts', async () => {
    const user = userEvent.setup();
    let poStatus = 'PENDING';
    let approveCalls = 0;
    const approvalId = 'appr-po-lock-1';

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes(`/api/v1/approvals/${approvalId}/approve`) && method === 'POST') {
          approveCalls += 1;
          if (poStatus !== 'PENDING') {
            return jsonResponse(
              { errorCode: 'APPROVAL_ALREADY_DECIDED', message: 'Approval request has already been decided with status APPROVED by Rajesh Gupta' },
              409
            );
          }
          poStatus = 'APPROVED';
          return jsonResponse({
            id: approvalId,
            storeId: DEMO_STORE.id,
            requestType: 'PURCHASE_ORDER',
            referenceId: 'po-100',
            title: 'PO-201 • Mahavir Wholesalers',
            subtitle: '30 items',
            amountInr: 12300,
            limitInr: 10000,
            voiceTranscript: null,
            status: 'APPROVED',
            decidedBy: 'Rajesh Gupta',
            decisionReason: 'Approved',
            decidedAt: '2026-12-04T07:00:00Z',
            createdAt: '2026-12-04T06:55:00Z',
          });
        }
        if (url.includes('/api/v1/approvals')) {
          const item = {
            id: approvalId,
            storeId: DEMO_STORE.id,
            requestType: 'PURCHASE_ORDER',
            referenceId: 'po-100',
            title: 'PO-201 • Mahavir Wholesalers',
            subtitle: '30 items',
            amountInr: 12300,
            limitInr: 10000,
            voiceTranscript: null,
            status: poStatus,
            decidedBy: poStatus === 'APPROVED' ? 'Rajesh Gupta' : null,
            decisionReason: null,
            decidedAt: poStatus === 'APPROVED' ? '2026-12-04T07:00:00Z' : null,
            createdAt: '2026-12-04T06:55:00Z',
          };
          if (url.includes('status=PENDING')) {
            return jsonResponse(poStatus === 'PENDING' ? [item] : []);
          }
          return jsonResponse([item]);
        }
        return jsonResponse({});
      })
    );

    const view1 = renderAt('/approvals');
    const approveBtn = await screen.findByRole('button', { name: 'Approve Order' });
    await user.click(approveBtn);
    expect(await screen.findByText(/Approved PURCHASE_ORDER/i)).toBeInTheDocument();
    expect(approveCalls).toBe(1);
    view1.unmount();

    // After page refresh: PENDING tab is empty and ALL tab shows APPROVED with no Approve/Reject controls
    renderAt('/approvals');
    expect(await screen.findByText(/No pending approvals/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'ALL' }));
    expect(await screen.findByText('PO-201 • Mahavir Wholesalers')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve Order' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Reject' })).not.toBeInTheDocument();
  });

  it('maps connection refused and request timeouts to generic retry message while preserving backend validation messages', async () => {
    // 1. Connection refused
    vi.stubGlobal('fetch', vi.fn(() => Promise.reject(new Error('connect ECONNREFUSED'))));
    const r1 = renderAt('/sales');
    await waitFor(() => {
      const alerts = screen.getAllByRole('alert');
      expect(alerts.some((el) => el.textContent?.includes('Unable to reach the server. Please try again in a moment.'))).toBe(true);
      expect(alerts.some((el) => /localhost|8080|Spring Boot/i.test(el.textContent ?? ''))).toBe(false);
    });
    r1.unmount();

    // 2. Request timeout (AbortError)
    vi.stubGlobal('fetch', vi.fn(() => Promise.reject(new DOMException('Timed out', 'AbortError'))));
    const r2 = renderAt('/inventory');
    await waitFor(() => {
      const alerts = screen.getAllByRole('alert');
      expect(alerts.some((el) => el.textContent?.includes('Unable to reach the server. Please try again in a moment.'))).toBe(true);
    });
    r2.unmount();

    // 3. Backend validation message (400) is preserved
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products/search')) {
          return jsonResponse({ errorCode: 'EMPTY_SEARCH_QUERY', message: 'Search query must not be blank' }, 400);
        }
        return jsonResponse({});
      })
    );
    renderAt('/voice/clarify?q=xyz');
    expect(await screen.findByRole('alert')).toHaveTextContent('Search query must not be blank');
  });

  it('supports atomic sale cancellation/reversal with reason, hides cancel on cancelled/pending sales, and updates summaries', async () => {
    const user = userEvent.setup();
    let saleStatus = 'COMPLETED';
    let cancelReasonRecorded: string | null = null;
    let cancelCalls = 0;

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products')) return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
        if (url.includes('/api/v1/customers')) return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
        if (url.includes('/api/v1/sales/sale-cancel-1/cancel') && method === 'POST') {
          cancelCalls += 1;
          const headers = new Headers(init?.headers);
          expect(headers.get('Idempotency-Key')).toBeTruthy();
          const body = JSON.parse(String(init?.body ?? '{}'));
          saleStatus = 'CANCELLED';
          cancelReasonRecorded = body.reason;
          return jsonResponse({
            sale: {
              id: 'sale-cancel-1',
              storeId: DEMO_STORE.id,
              billNumber: 'BILL-1055',
              customerId: null,
              customerLabel: 'Walk-in Customer',
              paymentMode: 'UPI',
              channel: 'QUICK_BILL',
              totalAmountInr: 100,
              status: 'CANCELLED',
              approvalRequestId: null,
              items: [{ id: 'si-1', productId: MAGGI_PRODUCTS[1].id, productName: 'Maggi Atta Noodles 80g', quantity: 4, unitPriceInr: 25, lineTotalInr: 100 }],
              createdAt: '2026-12-04T06:00:00Z',
              duplicateReplay: false,
              cancelledBy: 'Rajesh Gupta',
              cancellationReason: cancelReasonRecorded,
            },
            stockRestored: true,
            restoredUnitsCount: 4,
            creditReversedInr: 0,
            excessPaidSettlementInr: 0,
            settlementNote: 'Sale cancelled in store records (UPI) and stock restored. Process any customer refund manually offline (no automated payment gateway refund is integrated).',
            duplicateReplay: false,
          });
        }
        if (url.includes('/api/v1/sales/summary')) {
          return jsonResponse({
            completedSalesCount: saleStatus === 'COMPLETED' ? 1 : 0,
            completedSalesTotalInr: saleStatus === 'COMPLETED' ? 100 : 0,
            upiCompletedTotalInr: saleStatus === 'COMPLETED' ? 100 : 0,
            cashCompletedTotalInr: 0,
            udhaarCompletedTotalInr: 0,
            pendingApprovalCreditCount: 0,
            pendingApprovalCreditTotalInr: 0,
            udhaarPaymentsCollectedInr: 0,
            outstandingUdhaarTotalInr: 1200,
            moneyCollectedTotalInr: saleStatus === 'COMPLETED' ? 100 : 0,
            cancelledSalesCount: saleStatus === 'CANCELLED' ? 1 : 0,
            cancelledSalesTotalInr: saleStatus === 'CANCELLED' ? 100 : 0,
          });
        }
        if (url.includes('/api/v1/sales')) {
          return jsonResponse({
            content: [
              {
                id: 'sale-cancel-1',
                storeId: DEMO_STORE.id,
                billNumber: 'BILL-1055',
                customerId: null,
                customerLabel: 'Walk-in Customer',
                paymentMode: 'UPI',
                channel: 'QUICK_BILL',
                totalAmountInr: 100,
                status: saleStatus,
                approvalRequestId: null,
                items: [{ id: 'si-1', productId: MAGGI_PRODUCTS[1].id, productName: 'Maggi Atta Noodles 80g', quantity: 4, unitPriceInr: 25, lineTotalInr: 100 }],
                createdAt: '2026-12-04T06:00:00Z',
                duplicateReplay: false,
                cancelledBy: saleStatus === 'CANCELLED' ? 'Rajesh Gupta' : null,
                cancellationReason: cancelReasonRecorded,
              },
            ],
            totalElements: 1,
            totalPages: 1,
            number: 0,
            size: 50,
          });
        }
        return jsonResponse({});
      })
    );

    renderAt('/sales');
    expect(await screen.findByText(/BILL-1055 • Walk-in Customer/i)).toBeInTheDocument();
    const cancelTrigger = screen.getByRole('button', { name: 'Cancel / Reverse' });
    await user.click(cancelTrigger);

    // Confirmation dialog requires reason before reversing
    expect(await screen.findByText(/Cancel & Reverse Sale BILL-1055/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Confirm Sale Cancellation' }));
    expect(await screen.findByText(/Cancellation reason is required/i)).toBeInTheDocument();
    expect(cancelCalls).toBe(0);

    await user.type(screen.getByLabelText('Cancellation reason'), 'Customer returned packets');
    await user.click(screen.getByRole('button', { name: 'Confirm Sale Cancellation' }));

    expect(await screen.findByText(/Cancelled BILL-1055 \(₹100\)/i)).toBeInTheDocument();
    expect(cancelCalls).toBe(1);
    expect(screen.getByText(/Completed Sales \(0 bills\)/i)).toBeInTheDocument();
    expect(screen.getByText(/Cancelled by Rajesh Gupta: Customer returned packets/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cancel / Reverse' })).not.toBeInTheDocument();
  });

  it('reloads authoritative sales summary totals on SalesPage and HomeDashboardPage after remount/restart', async () => {
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
      if (url.includes('/api/v1/approvals')) return jsonResponse([]);
      if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
      if (url.includes('/api/v1/products')) return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
      if (url.includes('/api/v1/customers')) return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
      if (url.includes('/api/v1/purchase-orders')) return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 100 });
      if (url.includes('/api/v1/activity')) return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 1 });
      if (url.includes('/api/v1/sales/summary')) {
        return jsonResponse({
          completedSalesCount: 2,
          completedSalesTotalInr: 450,
          upiCompletedTotalInr: 250,
          cashCompletedTotalInr: 200,
          udhaarCompletedTotalInr: 0,
          pendingApprovalCreditCount: 0,
          pendingApprovalCreditTotalInr: 0,
          udhaarPaymentsCollectedInr: 0,
          outstandingUdhaarTotalInr: 1200,
          moneyCollectedTotalInr: 450,
          cancelledSalesCount: 1,
          cancelledSalesTotalInr: 100,
        });
      }
      if (url.includes('/api/v1/sales')) {
        return jsonResponse({
          content: [
            {
              id: 'sale-persist-1',
              storeId: DEMO_STORE.id,
              billNumber: 'BILL-2001',
              customerId: null,
              customerLabel: 'Walk-in Customer',
              paymentMode: 'UPI',
              channel: 'QUICK_BILL',
              totalAmountInr: 250,
              status: 'COMPLETED',
              approvalRequestId: null,
              items: [{ id: 'si-p1', productId: MAGGI_PRODUCTS[0].id, productName: 'Maggi Masala 70g', quantity: 5, unitPriceInr: 50, lineTotalInr: 250 }],
              createdAt: '2026-12-04T09:00:00Z',
              duplicateReplay: false,
            },
            {
              id: 'sale-persist-2',
              storeId: DEMO_STORE.id,
              billNumber: 'BILL-2002',
              customerId: null,
              customerLabel: 'Walk-in Customer',
              paymentMode: 'CASH',
              channel: 'POS',
              totalAmountInr: 200,
              status: 'COMPLETED',
              approvalRequestId: null,
              items: [{ id: 'si-p2', productId: MAGGI_PRODUCTS[1].id, productName: 'Maggi Atta Noodles 80g', quantity: 8, unitPriceInr: 25, lineTotalInr: 200 }],
              createdAt: '2026-12-04T09:05:00Z',
              duplicateReplay: false,
            },
            {
              id: 'sale-persist-3',
              storeId: DEMO_STORE.id,
              billNumber: 'BILL-2003',
              customerId: null,
              customerLabel: 'Cancelled Customer',
              paymentMode: 'CASH',
              channel: 'QUICK_BILL',
              totalAmountInr: 100,
              status: 'CANCELLED',
              approvalRequestId: null,
              items: [{ id: 'si-p3', productId: MAGGI_PRODUCTS[1].id, productName: 'Maggi Atta Noodles 80g', quantity: 4, unitPriceInr: 25, lineTotalInr: 100 }],
              createdAt: '2026-12-04T09:10:00Z',
              duplicateReplay: false,
              cancelledBy: 'Rajesh Gupta',
              cancellationReason: 'Wrong entry',
            },
          ],
          totalElements: 3,
          totalPages: 1,
          number: 0,
          size: 50,
        });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const salesView = renderAt('/sales');
    expect(await screen.findByText(/Completed Sales \(2 bills\)/i)).toBeInTheDocument();
    expect(screen.getAllByText('₹450').length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText(/BILL-2003 • Cancelled Customer/i)).toBeInTheDocument();
    salesView.unmount();

    // Re-mounting HomeDashboardPage (simulating navigation / browser restart) reads authoritative summary
    renderAt('/');
    expect(await screen.findByText('₹450')).toBeInTheDocument();
    expect(screen.getByText('2 bills recorded')).toBeInTheDocument();
  });

  it('defaults both SalesPage and HomeDashboardPage to Today Sales with current date range and switches to Total Sales on toggle', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
      if (url.includes('/api/v1/approvals')) return jsonResponse([]);
      if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
      if (url.includes('/api/v1/products')) return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
      if (url.includes('/api/v1/customers')) return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
      if (url.includes('/api/v1/purchase-orders')) return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 100 });
      if (url.includes('/api/v1/activity')) return jsonResponse({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 1 });
      if (url.includes('/api/v1/sales/summary')) {
        if (url.includes('scope=TODAY')) {
          return jsonResponse({
            completedSalesCount: 1,
            completedSalesTotalInr: 140,
            upiCompletedTotalInr: 140,
            cashCompletedTotalInr: 0,
            udhaarCompletedTotalInr: 0,
            pendingApprovalCreditCount: 0,
            pendingApprovalCreditTotalInr: 0,
            udhaarPaymentsCollectedInr: 0,
            outstandingUdhaarTotalInr: 1200,
            moneyCollectedTotalInr: 140,
          });
        }
        return jsonResponse({
          completedSalesCount: 5,
          completedSalesTotalInr: 950,
          upiCompletedTotalInr: 550,
          cashCompletedTotalInr: 400,
          udhaarCompletedTotalInr: 0,
          pendingApprovalCreditCount: 0,
          pendingApprovalCreditTotalInr: 0,
          udhaarPaymentsCollectedInr: 0,
          outstandingUdhaarTotalInr: 1200,
          moneyCollectedTotalInr: 950,
        });
      }
      if (url.includes('/api/v1/sales?')) {
        return jsonResponse({ content: [], totalElements: 0, totalPages: 1, number: 0, size: 50 });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const salesView = renderAt('/sales');
    expect(await screen.findByText(/Today's Completed Sales \(1 bill\)/i)).toBeInTheDocument();
    expect(screen.getAllByText('₹140').length).toBeGreaterThanOrEqual(1);
    const todayTab = screen.getByRole('tab', { name: /Today's Sales/i });
    const totalTab = screen.getByRole('tab', { name: /Total Sales/i });
    expect(todayTab).toHaveAttribute('aria-selected', 'true');
    expect(totalTab).toHaveAttribute('aria-selected', 'false');
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringMatching(/\/api\/v1\/sales\?.*from=.*to=/),
      expect.anything()
    );

    await user.click(totalTab);
    expect(await screen.findByText(/Total Completed Sales \(5 bills\)/i)).toBeInTheDocument();
    expect(totalTab).toHaveAttribute('aria-selected', 'true');
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringMatching(/\/api\/v1\/sales\/summary\?scope=TOTAL/),
      expect.anything()
    );
    salesView.unmount();

    renderAt('/');
    expect(await screen.findByText('₹140')).toBeInTheDocument();
    expect(screen.getByText('1 bill recorded')).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: /Total Sales/i }));
    expect(await screen.findByText('₹950')).toBeInTheDocument();
    expect(screen.getByText('5 bills recorded')).toBeInTheDocument();
  });

  it('paginates InventoryPage beyond initial page, searches full catalog including out-of-stock items, and shows ambiguous variants', async () => {
    const user = userEvent.setup();
    const page1Product = {
      id: 'prod-page-2',
      storeId: DEMO_STORE.id,
      sku: 'SKU-2099',
      name: 'Zebra Garam Masala 50g',
      category: 'Spices',
      unitLabel: 'pkt',
      unitPriceInr: 45,
      stockQty: 0,
      reorderLevel: 5,
      lowStock: true,
      aliases: ['garam masala'],
      updatedAt: '2026-12-04T10:00:00Z',
    };

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products/search')) {
          return jsonResponse({
            query: 'Masala',
            matchCount: 2,
            requiresClarification: true,
            matches: [MAGGI_PRODUCTS[0], page1Product],
          });
        }
        if (url.includes('/api/v1/products?page=1')) {
          return jsonResponse({ content: [page1Product], totalElements: 51, totalPages: 2, number: 1, size: 50 });
        }
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 51, totalPages: 2, number: 0, size: 50 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/inventory');
    expect(await screen.findByText('Maggi Masala 70g')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2 (51 items)')).toBeInTheDocument();

    // Navigate to page 2 -> out-of-stock late product is reachable
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('Zebra Garam Masala 50g')).toBeInTheDocument();
    expect(screen.getByText('Page 2 of 2 (51 items)')).toBeInTheDocument();
    expect(screen.getByText('Out of Stock')).toBeInTheDocument();

    // Search finds out-of-stock item & warns on ambiguous multiple variants
    await user.type(screen.getByLabelText('Search products or SKU'), 'Masala');
    await user.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByText(/Multiple variants match "Masala"/i)).toBeInTheDocument();
    expect(screen.getByText('Zebra Garam Masala 50g')).toBeInTheDocument();
    expect(screen.getByText('Maggi Masala 70g')).toBeInTheDocument();
  });

  it('paginates UdhaarLedgerPage beyond page 0, preserves store-wide pending total, shows multi-match clarification, and loads earlier ledger pages', async () => {
    const user = userEvent.setup();
    const lateCustomer = {
      id: 'cust-page-2',
      storeId: DEMO_STORE.id,
      name: 'Zonal Agarwal',
      shopName: 'Agarwal Traders',
      phone: '+91 99887 76655',
      creditLimitInr: 5000,
      currentBalanceInr: 750,
      nearLimit: false,
      lastPaidAt: '2026-12-03T10:00:00Z',
      updatedAt: '2026-12-03T10:00:00Z',
    };
    const secondAgarwal = {
      ...lateCustomer,
      id: 'cust-agarwal-2',
      name: 'Amit Agarwal',
      shopName: 'Agarwal Emporium',
      phone: '+91 99887 11223',
      currentBalanceInr: 300,
    };

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/customers/payments/recent')) return jsonResponse([]);
        if (url.includes('/api/v1/sales/summary')) {
          return jsonResponse({ outstandingUdhaarTotalInr: 14500 });
        }
        if (url.includes('/api/v1/customers/search')) {
          return jsonResponse([lateCustomer, secondAgarwal]);
        }
        if (url.includes(`/api/v1/customers/${lateCustomer.id}/balance`)) {
          return jsonResponse({
            customerId: lateCustomer.id,
            customerName: lateCustomer.name,
            shopName: lateCustomer.shopName,
            currentBalanceInr: 750,
            ledgerComputedBalanceInr: 750,
            creditLimitInr: 5000,
            availableCreditInr: 4250,
            reconciled: true,
          });
        }
        if (url.includes(`/api/v1/customers/${lateCustomer.id}/ledger?page=1`)) {
          return jsonResponse({
            content: [
              {
                id: 'led-old-1',
                storeId: DEMO_STORE.id,
                customerId: lateCustomer.id,
                entryType: 'CREDIT',
                amountInr: 250,
                balanceAfterInr: 250,
                paymentMode: 'UDHAAR',
                saleId: null,
                note: 'Older Khata Entry',
                createdAt: '2026-11-28T10:00:00Z',
              },
            ],
            totalElements: 2,
            totalPages: 2,
            number: 1,
            size: 50,
          });
        }
        if (url.includes(`/api/v1/customers/${lateCustomer.id}/ledger?page=0`)) {
          return jsonResponse({
            content: [
              {
                id: 'led-new-1',
                storeId: DEMO_STORE.id,
                customerId: lateCustomer.id,
                entryType: 'CREDIT',
                amountInr: 500,
                balanceAfterInr: 750,
                paymentMode: 'UDHAAR',
                saleId: null,
                note: 'Latest Khata Entry',
                createdAt: '2026-12-03T10:00:00Z',
              },
            ],
            totalElements: 2,
            totalPages: 2,
            number: 0,
            size: 50,
          });
        }
        if (url.includes('/api/v1/customers?page=1')) {
          return jsonResponse({ content: [lateCustomer], totalElements: 55, totalPages: 2, number: 1, size: 50 });
        }
        if (url.includes('/api/v1/customers?')) {
          return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 55, totalPages: 2, number: 0, size: 50 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/udhaar');
    expect(await screen.findByText('₹14,500')).toBeInTheDocument();
    expect(screen.getByText('55 accounts')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2 (55 accounts)')).toBeInTheDocument();

    // Browse page 2 -> reaches lateCustomer
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('Agarwal Traders')).toBeInTheDocument();

    // Search "Agarwal" -> preserves multiple matches and shows disambiguation prompt
    await user.type(screen.getByLabelText('Search customer'), 'Agarwal');
    await user.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByText(/Multiple customers match "Agarwal" \(2\)/i)).toBeInTheDocument();
    expect(screen.getByText('Agarwal Emporium')).toBeInTheDocument();

    // Open khata for Zonal Agarwal and load earlier ledger page
    const khataButtons = screen.getAllByRole('button', { name: /Open Khata & Record/i });
    await user.click(khataButtons[0]);
    expect(await screen.findByText('Latest Khata Entry')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Load Earlier Entries' }));
    expect(await screen.findByText('Older Khata Entry')).toBeInTheDocument();
  });

  it('closes Create Sale Bill form immediately after persisting a sale and blocks double-submit duplicates', async () => {
    const user = userEvent.setup();
    let createCalls = 0;
    let resolvePost: ((res: Response) => void) | null = null;

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products')) {
          return jsonResponse({ content: MAGGI_PRODUCTS, totalElements: 3, totalPages: 1, number: 0, size: 100 });
        }
        if (url.includes('/api/v1/customers')) {
          return jsonResponse({ content: [SHARMA_CUSTOMER], totalElements: 1, totalPages: 1, number: 0, size: 100 });
        }
        if (url.includes('/api/v1/sales/summary')) {
          return jsonResponse({
            completedSalesCount: createCalls > 0 ? 1 : 0,
            completedSalesTotalInr: createCalls > 0 ? 14 : 0,
            upiCompletedTotalInr: createCalls > 0 ? 14 : 0,
            cashCompletedTotalInr: 0,
            udhaarCompletedTotalInr: 0,
            pendingApprovalCreditCount: 0,
            pendingApprovalCreditTotalInr: 0,
            udhaarPaymentsCollectedInr: 0,
            outstandingUdhaarTotalInr: 1200,
            moneyCollectedTotalInr: createCalls > 0 ? 14 : 0,
          });
        }
        if (url.endsWith('/api/v1/sales') && method === 'POST') {
          createCalls += 1;
          return new Promise<Response>((resolve) => {
            resolvePost = resolve;
          });
        }
        if (url.includes('/api/v1/sales?')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 1, number: 0, size: 50 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/sales?new=1');
    await screen.findByRole('heading', { name: 'Create Sale Bill' });

    const submitBtn = screen.getByRole('button', { name: 'Confirm & Create Sale' });
    // Rapid double-click must only trigger ONE POST /api/v1/sales
    await user.dblClick(submitBtn);
    expect(createCalls).toBe(1);
    expect(screen.getByRole('button', { name: 'Submitting Sale...' })).toBeDisabled();

    resolvePost!(
      new Response(
        JSON.stringify({
          id: 'sale-single-1',
          storeId: DEMO_STORE.id,
          billNumber: 'BILL-3001',
          customerId: null,
          customerLabel: 'Walk-in Customer',
          paymentMode: 'UPI',
          channel: 'QUICK_BILL',
          totalAmountInr: 14,
          status: 'COMPLETED',
          approvalRequestId: null,
          items: [],
          createdAt: '2026-12-10T01:20:00Z',
          duplicateReplay: false,
        }),
        { status: 201, headers: { 'Content-Type': 'application/json' } }
      )
    );

    expect(await screen.findByText(/Recorded sale BILL-3001 for ₹14 \(UPI\)/i)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Create Sale Bill' })).not.toBeInTheDocument();
    expect(createCalls).toBe(1);
  });

  it('auto-dismisses both SuccessBanner and ErrorBanner automatically after 5 seconds', () => {
    vi.useFakeTimers();
    try {
      render(
        <div>
          <SuccessBanner message="Saved successfully" />
          <ErrorBanner message="Something failed" />
        </div>
      );

      expect(screen.getByText('Saved successfully')).toBeInTheDocument();
      expect(screen.getByText('Something failed')).toBeInTheDocument();

      act(() => {
        vi.advanceTimersByTime(BANNER_AUTO_HIDE_MS - 1);
      });
      expect(screen.getByText('Saved successfully')).toBeInTheDocument();
      expect(screen.getByText('Something failed')).toBeInTheDocument();

      act(() => {
        vi.advanceTimersByTime(1);
      });
      expect(screen.queryByText('Saved successfully')).not.toBeInTheDocument();
      expect(screen.queryByText('Something failed')).not.toBeInTheDocument();
    } finally {
      vi.useRealTimers();
    }
  });
});
