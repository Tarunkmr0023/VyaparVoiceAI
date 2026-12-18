import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../app/App';
import { AuthProvider } from '../app/AuthContext';
import { StoreProvider } from '../app/StoreContext';
import { ThemeProvider } from '../app/ThemeContext';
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
    <ThemeProvider>
      <AuthProvider initialAuth={{ accessToken: 'jwt-final-gap', store: DEMO_STORE }}>
        <StoreProvider>
          <MemoryRouter initialEntries={[route]}>
            <AppRoutes />
          </MemoryRouter>
        </StoreProvider>
      </AuthProvider>
    </ThemeProvider>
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

    // Add customer rejects +91 prefix or non-10-digit phone before calling API
    await user.click(screen.getByRole('button', { name: /\+ Add Customer/i }));
    await user.type(screen.getByLabelText('Customer Name'), 'Mohan Lal');
    await user.type(screen.getByLabelText('Shop / Business Name'), 'Mohan Kirana');
    const phoneInput = screen.getByLabelText('Phone Number') as HTMLInputElement;
    await user.type(phoneInput, '98111');
    await user.click(screen.getByRole('button', { name: 'Create Customer' }));
    expect(await screen.findByText(/Phone number must be exactly 10 digits without \+91 or any prefix/i)).toBeInTheDocument();
    expect(createdPayload).toEqual({});

    await user.clear(phoneInput);
    await user.type(phoneInput, '9811122334');
    const limitInput = screen.getByLabelText(/Credit Limit/i) as HTMLInputElement;
    await user.clear(limitInput);
    await user.type(limitInput, '4500');
    await user.click(screen.getByRole('button', { name: 'Create Customer' }));

    expect(await screen.findByText(/Added customer Mohan Lal/i)).toBeInTheDocument();
    expect(createdPayload.name).toBe('Mohan Lal');
    expect(createdPayload.phone).toBe('9811122334');
    expect(createdPayload.creditLimitInr).toBe(4500);

    // Edit newly created customer also rejects invalid non-10-digit phone (+91 prefix)
    const editButtons = await screen.findAllByRole('button', { name: 'Edit Customer' });
    await user.click(editButtons[1]);
    const nameEdit = screen.getByLabelText('Customer Name') as HTMLInputElement;
    expect(nameEdit.value).toBe('Mohan Lal');
    const phoneEdit = screen.getByLabelText('Phone Number') as HTMLInputElement;
    await user.clear(phoneEdit);
    await user.type(phoneEdit, '+919811122');
    await user.click(screen.getByRole('button', { name: 'Save Customer Changes' }));
    expect(await screen.findByText(/Phone number must be exactly 10 digits without \+91 or any prefix/i)).toBeInTheDocument();
    expect(updatedPayload).toEqual({});

    await user.clear(phoneEdit);
    await user.type(phoneEdit, '9811122335');
    await user.clear(nameEdit);
    await user.type(nameEdit, 'Mohan Lal Gupta');
    await user.click(screen.getByRole('button', { name: 'Save Customer Changes' }));

    expect(await screen.findByText(/Updated customer Mohan Lal Gupta/i)).toBeInTheDocument();
    expect(updatedPayload.phone).toBe('9811122335');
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
    const supPhoneInput = screen.getByLabelText('Supplier Phone') as HTMLInputElement;
    await user.type(supPhoneInput, '+9198990');
    await user.click(screen.getByRole('button', { name: 'Save Supplier' }));
    expect(await screen.findByText(/Phone number must be exactly 10 digits without \+91 or any prefix/i)).toBeInTheDocument();

    await user.clear(supPhoneInput);
    await user.type(supPhoneInput, '9899012345');
    await user.click(screen.getByRole('button', { name: 'Save Supplier' }));

    expect(await screen.findByText(/Added supplier Shree Ganesh Traders/i)).toBeInTheDocument();
    const supplierSelect = screen.getByLabelText('Supplier') as HTMLSelectElement;
    expect(supplierSelect.value).toBe('aaaa9999-1111-1111-1111-111111111111');
  });

  it('auto-triggers debounced search while typing without requiring Search button click on Inventory and Udhaar pages', async () => {
    const user = userEvent.setup();
    let productSearchCalls = 0;
    let customerSearchCalls = 0;

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/sales/summary')) return jsonResponse({ outstandingUdhaarTotalInr: 1200 });
        if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
        if (url.includes('/api/v1/products/out-of-stock')) return jsonResponse([]);
        if (url.includes('/api/v1/products/search?q=Parle')) {
          productSearchCalls += 1;
          return jsonResponse({
            query: 'Parle',
            matchCount: 1,
            requiresClarification: false,
            matches: [
              {
                id: 'bbbb-parle',
                storeId: DEMO_STORE.id,
                sku: 'SKU-PG10',
                name: 'Parle G Gold',
                category: 'Biscuits',
                unitLabel: 'pkt',
                unitPriceInr: 10,
                stockQty: 25,
                reorderLevel: 5,
                lowStock: false,
                aliases: [],
                updatedAt: '2026-12-09T10:00:00Z',
              },
            ],
          });
        }
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 1, number: 0, size: 50 });
        }
        if (url.includes('/api/v1/customers/payments/recent')) return jsonResponse([]);
        if (url.includes('/api/v1/customers/search?q=Ramesh')) {
          customerSearchCalls += 1;
          return jsonResponse([
            {
              id: 'cccc1111-1111-1111-1111-111111111111',
              storeId: DEMO_STORE.id,
              name: 'Ramesh Sharma',
              shopName: 'Sharma Stores',
              phone: '9811244019',
              creditLimitInr: 5000,
              currentBalanceInr: 1200,
              nearLimit: false,
              lastPaidAt: '2026-12-01T10:00:00Z',
              updatedAt: '2026-12-01T10:00:00Z',
            },
          ]);
        }
        if (url.includes('/api/v1/customers?')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 1, number: 0, size: 50 });
        }
        return jsonResponse({});
      })
    );

    const { unmount } = renderAt('/inventory');
    const prodSearch = await screen.findByLabelText('Search products or SKU');
    // Type without clicking the Search button
    await user.type(prodSearch, 'Parle');
    expect(await screen.findByText('Parle G Gold')).toBeInTheDocument();
    expect(productSearchCalls).toBe(1);
    unmount();

    renderAt('/udhaar');
    const custSearch = await screen.findByLabelText('Search customer');
    // Type without clicking the Search button
    await user.type(custSearch, 'Ramesh');
    expect(await screen.findByText('Sharma Stores')).toBeInTheDocument();
    expect(customerSearchCalls).toBe(1);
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

  it('displays suppliers inside Inventory, auto-searches, enforces 10-digit phone, and edits supplier details', async () => {
    const user = userEvent.setup();
    let suppliers = [
      {
        id: 'ssss1001-1111-1111-1111-111111111111',
        storeId: DEMO_STORE.id,
        name: 'Shree Ganesh Wholesalers',
        contactName: 'Rakesh Agarwal',
        phone: '9811002233',
        gstin: '07AAACG1111K1Z5',
        address: 'Naya Bazar, Delhi',
      },
    ];
    let createdSupplierBody: Record<string, unknown> = {};
    let updatedSupplierBody: Record<string, unknown> = {};

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
        if (url.includes('/api/v1/products/out-of-stock')) return jsonResponse([]);
        if (url.includes('/api/v1/products?')) {
          return jsonResponse({ content: [], totalElements: 0, totalPages: 1, number: 0, size: 50 });
        }
        if (url.includes('/api/v1/suppliers/search?q=')) {
          const query = decodeURIComponent(url.split('/api/v1/suppliers/search?q=')[1] ?? '').toLowerCase();
          return jsonResponse(
            suppliers.filter((s) => s.name.toLowerCase().includes(query))
          );
        }
        if (url.endsWith('/api/v1/suppliers') && method === 'POST') {
          createdSupplierBody = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>;
          const created = {
            id: 'ssss2002-1111-1111-1111-111111111111',
            storeId: DEMO_STORE.id,
            name: String(createdSupplierBody.name),
            contactName: (createdSupplierBody.contactName as string) ?? null,
            phone: (createdSupplierBody.phone as string) ?? null,
            gstin: (createdSupplierBody.gstin as string) ?? null,
            address: (createdSupplierBody.address as string) ?? null,
          };
          suppliers = [...suppliers, created];
          return jsonResponse(created, 201);
        }
        if (url.endsWith('/api/v1/suppliers/ssss1001-1111-1111-1111-111111111111') && method === 'PUT') {
          updatedSupplierBody = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>;
          suppliers = suppliers.map((s) =>
            s.id === 'ssss1001-1111-1111-1111-111111111111'
              ? {
                  ...s,
                  name: String(updatedSupplierBody.name ?? s.name),
                  contactName: (updatedSupplierBody.contactName as string) ?? null,
                  phone: (updatedSupplierBody.phone as string) ?? null,
                  gstin: (updatedSupplierBody.gstin as string) ?? null,
                  address: (updatedSupplierBody.address as string) ?? null,
                }
              : s
          );
          return jsonResponse(suppliers[0]);
        }
        if (url.endsWith('/api/v1/suppliers')) {
          return jsonResponse(suppliers);
        }
        return jsonResponse({});
      })
    );

    renderAt('/inventory');

    // Suppliers tab visible with count
    const suppliersTab = await screen.findByRole('tab', { name: /Suppliers \(1\)/i });
    await user.click(suppliersTab);
    expect(await screen.findByText('Shree Ganesh Wholesalers')).toBeInTheDocument();

    // Add supplier validates exact 10 digits on frontend
    await user.click(screen.getByRole('button', { name: 'Add Supplier' }));
    await user.type(screen.getByLabelText('Supplier Name'), 'Metro Cash Supply');
    await user.type(screen.getByLabelText('Phone Number'), '+919876543210');
    await user.click(screen.getByRole('button', { name: 'Save Supplier' }));
    expect(
      await screen.findByText('Phone number must be exactly 10 digits without +91 or any prefix.')
    ).toBeInTheDocument();

    await user.clear(screen.getByLabelText('Phone Number'));
    await user.type(screen.getByLabelText('Phone Number'), '9876543210');
    await user.click(screen.getByRole('button', { name: 'Save Supplier' }));
    expect(await screen.findByText(/Created supplier Metro Cash Supply/i)).toBeInTheDocument();
    expect(createdSupplierBody.phone).toBe('9876543210');

    // Select & Edit supplier with 10-digit phone validation
    await user.click(screen.getByText('Shree Ganesh Wholesalers'));
    await user.click(await screen.findByRole('button', { name: 'Edit Supplier' }));

    await user.clear(screen.getByLabelText('Edit Supplier Phone'));
    await user.type(screen.getByLabelText('Edit Supplier Phone'), '98110');
    await user.click(screen.getByRole('button', { name: 'Save Supplier Changes' }));
    expect(
      await screen.findByText('Phone number must be exactly 10 digits without +91 or any prefix.')
    ).toBeInTheDocument();

    await user.clear(screen.getByLabelText('Edit Supplier Phone'));
    await user.type(screen.getByLabelText('Edit Supplier Phone'), '9899887766');
    await user.clear(screen.getByLabelText('Edit Contact Name'));
    await user.type(screen.getByLabelText('Edit Contact Name'), 'Mohit Agarwal');
    await user.click(screen.getByRole('button', { name: 'Save Supplier Changes' }));

    expect(await screen.findByText(/Updated supplier Shree Ganesh Wholesalers/i)).toBeInTheDocument();
    expect(updatedSupplierBody.phone).toBe('9899887766');
    expect(updatedSupplierBody.contactName).toBe('Mohit Agarwal');

    // Auto-search while typing filters suppliers cleanly
    await user.type(screen.getByLabelText('Search suppliers'), 'Metro');
    expect(await screen.findByText('Metro Cash Supply')).toBeInTheDocument();
  });

  it('renders details and edit panels inline directly below the clicked item across Sales, Udhaar, and Inventory', async () => {
    const user = userEvent.setup();
    const sale1 = {
      id: 'sale-0001',
      storeId: DEMO_STORE.id,
      billNumber: 'BILL-001',
      channel: 'PORTAL',
      paymentMode: 'UPI',
      status: 'COMPLETED',
      customerId: null,
      customerLabel: 'First Customer',
      totalAmountInr: 120,
      approvalRequestId: null,
      createdAt: '2026-12-10T09:00:00Z',
      cancelledAt: null,
      cancelledBy: null,
      cancellationReason: null,
      items: [
        {
          id: 'line-1',
          productId: 'p1',
          productName: 'Maggi 70g',
          quantity: 1,
          unitPriceInr: 120,
          lineTotalInr: 120,
        },
      ],
    };
    const sale2 = { ...sale1, id: 'sale-0002', billNumber: 'BILL-002', customerLabel: 'Second Customer' };

    const cust1 = {
      id: 'cust-0001',
      storeId: DEMO_STORE.id,
      name: 'Ramesh',
      shopName: 'First Shop',
      phone: '9811111111',
      creditLimitInr: 5000,
      currentBalanceInr: 500,
      nearLimit: false,
      lastPaidAt: null,
      updatedAt: '2026-12-10T09:00:00Z',
    };
    const cust2 = { ...cust1, id: 'cust-0002', name: 'Suresh', shopName: 'Second Shop', phone: '9822222222' };

    const prod1 = {
      id: 'prod-0001',
      storeId: DEMO_STORE.id,
      sku: 'SKU-1',
      name: 'First Product',
      category: 'Snacks',
      unitLabel: 'pkt',
      unitPriceInr: 20,
      stockQty: 10,
      reorderLevel: 5,
      lowStock: false,
      aliases: [],
      updatedAt: '2026-12-10T09:00:00Z',
    };
    const prod2 = { ...prod1, id: 'prod-0002', sku: 'SKU-2', name: 'Second Product' };

    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/approvals')) return jsonResponse([]);
        if (url.includes('/api/v1/sales/summary')) return jsonResponse({ completedSalesCount: 2, completedSalesTotalInr: 240 });
        if (url.endsWith(`/api/v1/sales/${sale1.id}`)) return jsonResponse(sale1);
        if (url.includes('/api/v1/sales?')) return jsonResponse({ content: [sale1, sale2], totalElements: 2, totalPages: 1 });
        if (url.includes('/api/v1/customers/payments/recent')) return jsonResponse([]);
        if (url.includes(`/api/v1/customers/${cust1.id}/balance`)) {
          return jsonResponse({
            customerId: cust1.id,
            currentBalanceInr: 500,
            creditLimitInr: 5000,
            availableCreditInr: 4500,
            ledgerComputedBalanceInr: 500,
            reconciled: true,
          });
        }
        if (url.includes(`/api/v1/customers/${cust1.id}/ledger`)) return jsonResponse({ content: [], totalPages: 1, number: 0 });
        if (url.endsWith(`/api/v1/customers/${cust1.id}`)) return jsonResponse(cust1);
        if (url.includes('/api/v1/customers?')) return jsonResponse({ content: [cust1, cust2], totalElements: 2, totalPages: 1 });
        if (url.includes('/api/v1/products/low-stock')) return jsonResponse([]);
        if (url.includes('/api/v1/products/out-of-stock')) return jsonResponse([]);
        if (url.endsWith(`/api/v1/products/${prod1.id}/stock`)) {
          return jsonResponse({ productId: prod1.id, sku: prod1.sku, name: prod1.name, stockQty: 10, reorderLevel: 5, lowStock: false, unitLabel: 'pkt' });
        }
        if (url.endsWith(`/api/v1/products/${prod1.id}`)) return jsonResponse(prod1);
        if (url.includes('/api/v1/products?')) return jsonResponse({ content: [prod1, prod2], totalElements: 2, totalPages: 1 });
        if (url.endsWith('/api/v1/suppliers')) return jsonResponse([]);
        return jsonResponse({});
      })
    );

    const expectBetween = (beforeEl: HTMLElement, middleEl: HTMLElement, afterEl: HTMLElement) => {
      expect(beforeEl.compareDocumentPosition(middleEl) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      expect(middleEl.compareDocumentPosition(afterEl) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    };

    // 1. Sales: Details & Cancel appear directly under first sale, before second sale
    const salesRender = renderAt('/sales');
    const firstBillHeading = await screen.findByText(/BILL-001 • First Customer/i);
    const secondBillHeading = screen.getByText(/BILL-002 • Second Customer/i);
    const detailButtons = screen.getAllByRole('button', { name: 'Details' });
    await user.click(detailButtons[0]);
    const billDetailsSection = await screen.findByRole('region', { name: 'Bill Details: BILL-001' });
    expectBetween(firstBillHeading, billDetailsSection, secondBillHeading);

    const cancelButtons = screen.getAllByRole('button', { name: 'Cancel / Reverse' });
    await user.click(cancelButtons[0]);
    const cancelSection = await screen.findByRole('region', { name: 'Confirm sale cancellation' });
    expectBetween(firstBillHeading, cancelSection, secondBillHeading);
    salesRender.unmount();

    // 2. Udhaar: Edit Customer & Khata appear directly under first customer, before second customer
    const udhaarRender = renderAt('/udhaar');
    const firstShopHeading = await screen.findByText('First Shop');
    const secondShopHeading = screen.getByText('Second Shop');
    await user.click(screen.getAllByRole('button', { name: 'Edit Customer' })[0]);
    const editCustomerHeading = await screen.findByText('Edit Customer Details');
    expectBetween(firstShopHeading, editCustomerHeading, secondShopHeading);

    await user.click(screen.getAllByRole('button', { name: /Open Khata & Record/i })[0]);
    const khataSection = await screen.findByRole('region', { name: 'Selected customer khata' });
    expectBetween(firstShopHeading, khataSection, secondShopHeading);
    udhaarRender.unmount();

    // 3. Inventory: Product details appear directly under first product, before second product
    renderAt('/inventory');
    const firstProductHeading = await screen.findByText('First Product');
    const secondProductHeading = screen.getByText('Second Product');
    await user.click(firstProductHeading);
    const productDetailsSection = await screen.findByRole('region', { name: 'Selected product details' });
    expectBetween(firstProductHeading, productDetailsSection, secondProductHeading);
  });

  it('applies customer-selected website theme color dynamically via CSS variables and resets cleanly', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/api/v1/stores/current')) return jsonResponse(DEMO_STORE);
        if (url.includes('/api/v1/auth/languages')) {
          return jsonResponse([{ code: 'hinglish', label: 'Hinglish' }]);
        }
        return jsonResponse([]);
      })
    );

    renderAt('/setup');

    // Preset swatch selection updates document CSS variables immediately
    const blueSwatch = await screen.findByRole('button', { name: /Use Royal Blue theme/i });
    await user.click(blueSwatch);
    expect(document.documentElement.style.getPropertyValue('--color-primary-rgb').trim()).toBe('29 78 216');
    expect(document.documentElement.style.getPropertyValue('--color-on-primary-rgb').trim()).toBe('255 255 255');

    // Custom bright color from color picker switches --color-on-primary-rgb to dark legible ink
    const colorInput = screen.getByLabelText('Choose custom website theme color') as HTMLInputElement;
    // Simulate changing native color input cleanly
    await user.click(colorInput);
    const { fireEvent } = await import('@testing-library/react');
    fireEvent.change(colorInput, { target: { value: '#facc15' } });
    expect(document.documentElement.style.getPropertyValue('--color-primary-rgb').trim()).toBe('250 204 21');
    expect(document.documentElement.style.getPropertyValue('--color-on-primary-rgb').trim()).toBe('24 28 28');

    // Reset restores default Vyapar Teal (#005C55 -> 0 92 85)
    await user.click(screen.getByRole('button', { name: /Reset website theme color/i }));
    expect(document.documentElement.style.getPropertyValue('--color-primary-rgb').trim()).toBe('0 92 85');

    // Toggle dark mode switches html.dark class & dark surface CSS variables, and toggles back to light mode
    const modeSwitch = screen.getByRole('switch', { name: /Toggle dark mode/i });
    expect(modeSwitch).toHaveAttribute('aria-checked', 'false');
    await user.click(modeSwitch);
    expect(modeSwitch).toHaveAttribute('aria-checked', 'true');
    expect(document.documentElement.classList.contains('dark')).toBe(true);
    expect(document.documentElement.style.getPropertyValue('--color-surface-rgb').trim()).toBe('15 20 19');
    expect(document.documentElement.style.getPropertyValue('--color-on-surface-rgb').trim()).toBe('236 241 240');

    await user.click(modeSwitch);
    expect(modeSwitch).toHaveAttribute('aria-checked', 'false');
    expect(document.documentElement.classList.contains('dark')).toBe(false);
    expect(document.documentElement.style.getPropertyValue('--color-surface-rgb').trim()).toBe('247 250 248');
  });
});
