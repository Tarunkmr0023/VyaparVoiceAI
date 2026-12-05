import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../app/App';
import { AuthProvider } from '../app/AuthContext';
import { StoreProvider } from '../app/StoreContext';
import { mergeAssistantTranscriptDelta } from '../features/voice/transcriptUtils';
import { VoiceAudioGate } from '../services/voiceAudio';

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

function jsonResponse(body: unknown, status = 200) {
  return Promise.resolve(
    new Response(JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json', 'X-Correlation-Id': 'final-gap-corr' },
    })
  );
}

function renderAt(route: string) {
  return render(
    <AuthProvider initialAuth={{ accessToken: 'jwt-final-gap', store: DEMO_STORE }}>
      <StoreProvider>
        <MemoryRouter initialEntries={[route]}>
          <AppRoutes />
        </MemoryRouter>
      </StoreProvider>
    </AuthProvider>
  );
}

describe('Final Gap CRUD, Inventory Filter & Voice Audio/Transcript Regression Tests', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('supports Inventory All Items / Low Stock / Out of Stock tab switching, scoped search, and Product Edit prefill & save', async () => {
    const user = userEvent.setup();
    let maggiProduct = {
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
      updatedAt: '2026-12-05T10:00:00Z',
    };
    const lowStockAtta = {
      id: 'bbbb1001-1111-1111-1111-111111111111',
      storeId: DEMO_STORE.id,
      sku: 'SKU-1042',
      name: 'Aashirvaad Atta 10kg',
      category: 'Staples',
      unitLabel: 'bag',
      unitPriceInr: 410,
      stockQty: 3,
      reorderLevel: 5,
      lowStock: true,
      aliases: ['atta'],
      updatedAt: '2026-12-05T10:00:00Z',
    };
    const zeroStockMasala = {
      id: 'bbbb1099-1111-1111-1111-111111111111',
      storeId: DEMO_STORE.id,
      sku: 'SKU-1099',
      name: 'MDH Garam Masala 50g',
      category: 'Spices',
      unitLabel: 'pkt',
      unitPriceInr: 48,
      stockQty: 0,
      reorderLevel: 5,
      lowStock: true,
      aliases: ['garam masala'],
      updatedAt: '2026-12-05T10:00:00Z',
    };

    let putBodyCaptured: Record<string, unknown> = {};
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products/out-of-stock')) return jsonResponse([zeroStockMasala]);
        if (url.includes('/api/v1/products/low-stock')) return jsonResponse([lowStockAtta, zeroStockMasala]);
        if (url.includes('/api/v1/products/search')) {
          return jsonResponse({
            query: 'Masala',
            matchCount: 2,
            requiresClarification: true,
            matches: [maggiProduct, zeroStockMasala],
          });
        }
        if (url.endsWith(`/api/v1/products/${maggiProduct.id}`) && method === 'PUT') {
          putBodyCaptured = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>;
          maggiProduct = {
            ...maggiProduct,
            name: String(putBodyCaptured.name ?? maggiProduct.name),
            unitPriceInr: Number(putBodyCaptured.unitPriceInr ?? maggiProduct.unitPriceInr),
            reorderLevel: Number(putBodyCaptured.reorderLevel ?? maggiProduct.reorderLevel),
            aliases: (putBodyCaptured.aliases as string[]) ?? maggiProduct.aliases,
          };
          return jsonResponse(maggiProduct);
        }
        if (url.endsWith(`/api/v1/products/${maggiProduct.id}/stock`)) {
          return jsonResponse({
            productId: maggiProduct.id,
            sku: maggiProduct.sku,
            name: maggiProduct.name,
            stockQty: maggiProduct.stockQty,
            reorderLevel: maggiProduct.reorderLevel,
            lowStock: false,
            unitLabel: maggiProduct.unitLabel,
          });
        }
        if (url.endsWith(`/api/v1/products/${maggiProduct.id}`)) return jsonResponse(maggiProduct);
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({
            content: [maggiProduct, lowStockAtta, zeroStockMasala],
            totalElements: 3,
            totalPages: 1,
            number: 0,
            size: 50,
          });
        }
        return jsonResponse({});
      })
    );

    renderAt('/inventory');

    expect(await screen.findByText('Maggi Masala 70g')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /All Items \(3\)/i })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Low Stock \(2\)/i })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Out of Stock \(1\)/i })).toBeInTheDocument();

    // Edit Product details cleanly prefilled & never submits stockQty
    await user.click(screen.getByText('Maggi Masala 70g'));
    await user.click(await screen.findByRole('button', { name: 'Edit Product' }));

    const editNameInput = screen.getByLabelText('Edit Product Name') as HTMLInputElement;
    expect(editNameInput.value).toBe('Maggi Masala 70g');
    await user.clear(editNameInput);
    await user.type(editNameInput, 'Maggi Masala Special 70g');

    const editPriceInput = screen.getByLabelText(/Edit Unit Price/i) as HTMLInputElement;
    await user.clear(editPriceInput);
    await user.type(editPriceInput, '15');

    await user.click(screen.getByRole('button', { name: 'Save Product Changes' }));

    expect(await screen.findByText(/Updated product SKU-1055 — Maggi Masala Special 70g/i)).toBeInTheDocument();
    expect(putBodyCaptured.stockQty).toBeUndefined();
    expect(putBodyCaptured.unitPriceInr).toBe(15);

    // Search "Masala" inside All Items shows both Maggi & MDH Garam Masala
    await user.type(screen.getByLabelText('Search products or SKU'), 'Masala');
    await user.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByText('MDH Garam Masala 50g')).toBeInTheDocument();
    expect(screen.getAllByText('Maggi Masala Special 70g').length).toBeGreaterThanOrEqual(1);

    // Close details aside before switching tabs so list membership assertions are unambiguous
    await user.click(screen.getByRole('button', { name: 'Close product details' }));

    // Switch to Out of Stock -> preserves filter discipline: only stockQty <= 0 shown!
    await user.click(screen.getByRole('tab', { name: /Out of Stock/i }));
    expect(await screen.findByText('MDH Garam Masala 50g')).toBeInTheDocument();
    expect(screen.queryByText('Maggi Masala Special 70g')).not.toBeInTheDocument();
    expect(screen.queryByText('Aashirvaad Atta 10kg')).not.toBeInTheDocument();

    // Clear search -> Out of Stock list shows strictly zero-stock items
    await user.click(screen.getByRole('button', { name: /Clear search/i }));
    expect(await screen.findByText('MDH Garam Masala 50g')).toBeInTheDocument();
    expect(screen.queryByText('Aashirvaad Atta 10kg')).not.toBeInTheDocument();
  });

  it('creates and edits Udhaar customers cleanly while preserving balance and ledger flows', async () => {
    const user = userEvent.setup();
    let customers: Array<{
      id: string;
      storeId: string;
      name: string;
      shopName: string | null;
      phone: string | null;
      creditLimitInr: number;
      currentBalanceInr: number;
      nearLimit: boolean;
      lastPaidAt: string | null;
      updatedAt: string;
    }> = [
      {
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
      },
    ];

    let createdPayload: Record<string, unknown> = {};
    let updatedPayload: Record<string, unknown> = {};

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/sales/summary')) return jsonResponse({ outstandingUdhaarTotalInr: 1200 });
        if (url.includes('/api/v1/customers/payments/recent')) return jsonResponse([]);
        if (url.endsWith('/api/v1/customers') && method === 'POST') {
          createdPayload = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>;
          const created = {
            id: 'cccc9999-1111-1111-1111-111111111111',
            storeId: DEMO_STORE.id,
            name: String(createdPayload.name),
            shopName: (createdPayload.shopName as string) ?? null,
            phone: (createdPayload.phone as string) ?? null,
            creditLimitInr: Number(createdPayload.creditLimitInr ?? 3500),
            currentBalanceInr: 0,
            nearLimit: false,
            lastPaidAt: null,
            updatedAt: '2026-12-05T11:00:00Z',
          };
          customers = [...customers, created];
          return jsonResponse(created, 201);
        }
        if (url.endsWith('/api/v1/customers/cccc9999-1111-1111-1111-111111111111') && method === 'PUT') {
          updatedPayload = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>;
          customers = customers.map((c) =>
            c.id === 'cccc9999-1111-1111-1111-111111111111'
              ? {
                  ...c,
                  name: String(updatedPayload.name ?? c.name),
                  shopName: (updatedPayload.shopName as string) ?? c.shopName,
                  creditLimitInr: Number(updatedPayload.creditLimitInr ?? c.creditLimitInr),
                }
              : c
          );
          return jsonResponse(customers.find((c) => c.id === 'cccc9999-1111-1111-1111-111111111111'));
        }
        if (url.includes('/balance')) {
          const id = url.split('/customers/')[1].split('/balance')[0];
          const c = customers.find((x) => x.id === id) ?? customers[0];
          return jsonResponse({
            customerId: c.id,
            customerName: c.name,
            shopName: c.shopName,
            currentBalanceInr: c.currentBalanceInr,
            ledgerComputedBalanceInr: c.currentBalanceInr,
            creditLimitInr: c.creditLimitInr,
            availableCreditInr: Math.max(0, c.creditLimitInr - c.currentBalanceInr),
            reconciled: true,
          });
        }
        if (url.includes('/ledger')) return jsonResponse({ content: [], totalElements: 0, totalPages: 1, number: 0, size: 50 });
        if (url.endsWith('/api/v1/customers/cccc9999-1111-1111-1111-111111111111')) {
          return jsonResponse(customers.find((c) => c.id === 'cccc9999-1111-1111-1111-111111111111'));
        }
        if (url.includes('/api/v1/customers?')) {
          return jsonResponse({
            content: customers,
            totalElements: customers.length,
            totalPages: 1,
            number: 0,
            size: 50,
          });
        }
        return jsonResponse({});
      })
    );

    renderAt('/udhaar');
    expect(await screen.findByText('Sharma Stores')).toBeInTheDocument();

    // Add customer
    await user.click(screen.getByRole('button', { name: /\+ Add Customer/i }));
    await user.type(screen.getByLabelText('Customer Name'), 'Mohan Lal');
    await user.type(screen.getByLabelText('Shop / Business Name'), 'Mohan Kirana');
    await user.type(screen.getByLabelText('Phone Number'), '+91 98111 22334');
    const limitInput = screen.getByLabelText(/Credit Limit/i) as HTMLInputElement;
    await user.clear(limitInput);
    await user.type(limitInput, '4500');
    await user.click(screen.getByRole('button', { name: 'Create Customer' }));

    expect(await screen.findByText(/Added customer Mohan Lal/i)).toBeInTheDocument();
    expect(createdPayload.name).toBe('Mohan Lal');
    expect(createdPayload.creditLimitInr).toBe(4500);

    // Edit newly created customer
    const editButtons = await screen.findAllByRole('button', { name: 'Edit Customer' });
    await user.click(editButtons[1]);
    const nameEdit = screen.getByLabelText('Customer Name') as HTMLInputElement;
    expect(nameEdit.value).toBe('Mohan Lal');
    await user.clear(nameEdit);
    await user.type(nameEdit, 'Mohan Lal Gupta');
    await user.click(screen.getByRole('button', { name: 'Save Customer Changes' }));

    expect(await screen.findByText(/Updated customer Mohan Lal Gupta/i)).toBeInTheDocument();
    expect(updatedPayload.currentBalanceInr).toBeUndefined();
    await waitFor(() => expect(screen.getAllByText('Mohan Lal Gupta').length).toBeGreaterThan(0));
  });

  it('creates a new supplier from PurchaseOrdersPage and auto-selects it in the active PO draft', async () => {
    const user = userEvent.setup();
    let suppliers = [
      {
        id: 'aaaa1111-1111-1111-1111-111111111111',
        storeId: DEMO_STORE.id,
        name: 'Mahavir Wholesalers',
        contactName: 'Suresh Jain',
        phone: '+91 98100 11223',
        gstin: null,
        address: 'Khari Baoli',
      },
    ];
    const products = [
      {
        id: 'bbbb1001-1111-1111-1111-111111111111',
        storeId: DEMO_STORE.id,
        sku: 'SKU-1042',
        name: 'Aashirvaad Atta 10kg',
        category: 'Staples',
        unitLabel: 'bag',
        unitPriceInr: 410,
        stockQty: 3,
        reorderLevel: 5,
        lowStock: true,
        aliases: [],
        updatedAt: '2026-12-05T10:00:00Z',
      },
    ];

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/purchase-orders?')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 1, number: 0, size: 50 });
        }
        if (url.endsWith('/api/v1/suppliers') && method === 'POST') {
          const body = JSON.parse(String(init?.body ?? '{}'));
          const created = {
            id: 'aaaa9999-1111-1111-1111-111111111111',
            storeId: DEMO_STORE.id,
            name: body.name,
            contactName: body.contactName ?? null,
            phone: body.phone ?? null,
            gstin: body.gstin ?? null,
            address: body.address ?? null,
          };
          suppliers = [...suppliers, created];
          return jsonResponse(created, 201);
        }
        if (url.endsWith('/api/v1/suppliers')) return jsonResponse(suppliers);
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({ content: products, totalElements: 1, totalPages: 1, number: 0, size: 100 });
        }
        return jsonResponse({});
      })
    );

    renderAt('/purchase-orders');

    await user.click(await screen.findByRole('button', { name: /\+ New Draft/i }));
    await user.click(screen.getByRole('button', { name: /\+ New Supplier/i }));

    await user.type(screen.getByLabelText('Supplier Name'), 'Shree Ganesh Traders');
    await user.type(screen.getByLabelText('Contact Person'), 'Manoj');
    await user.click(screen.getByRole('button', { name: 'Save Supplier' }));

    expect(await screen.findByText(/Added supplier Shree Ganesh Traders/i)).toBeInTheDocument();
    const supplierSelect = screen.getByLabelText('Supplier') as HTMLSelectElement;
    expect(supplierSelect.value).toBe('aaaa9999-1111-1111-1111-111111111111');
  });

  it('merges spoken assistant deltas without duplication and keeps natural 600ms Hinglish pause uninterrupted before 800ms hangover EOS', () => {
    const first = mergeAssistantTranscriptDelta('', 'Ramesh Sharma ka balance ', false);
    const second = mergeAssistantTranscriptDelta(first, '₹1,200 hai.', true);
    expect(second).toBe('Ramesh Sharma ka balance ₹1,200 hai.');

    // Repeated final full text does not duplicate
    const dedup = mergeAssistantTranscriptDelta(
      'Ramesh Sharma ka balance',
      'Ramesh Sharma ka balance',
      true
    );
    expect(dedup).toBe('Ramesh Sharma ka balance');

    const gate = new VoiceAudioGate({ preRollFrames: 1 });
    expect(gate.processFrame('speech-1', 0.05, 100).speechStarted).toBe(true);
    // Natural pause at t=700ms (600ms elapsed <= 800ms hangover) continues cleanly without ending turn
    const pauseFrame = gate.processFrame('pause-600ms', 0.002, 700);
    expect(pauseFrame.speechEnded).toBe(false);
    expect(pauseFrame.gated).toBe(false);
    // Past 800ms default hangover signals utterance end cleanly
    const eosFrame = gate.processFrame('silence', 0.002, 950);
    expect(eosFrame.speechEnded).toBe(true);
    expect(eosFrame.gated).toBe(true);
  });
});
