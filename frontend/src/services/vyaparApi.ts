import { apiRequest } from './apiClient';
import type {
  ActivityLogResponse,
  AiTelemetrySummaryResponse,
  ApprovalResponse,
  AuthResponse,
  BalanceResponse,
  CancelSaleRequest,
  CancelSaleResponse,
  CreateCustomerRequest,
  CreateProductRequest,
  CreateSaleRequest,
  CreateSupplierRequest,
  CreditResponse,
  CustomerResponse,
  LanguageOption,
  LedgerEntryResponse,
  LoginRequest,
  LogoutResponse,
  PageResponse,
  PaymentReceiptResponse,
  ProductResponse,
  ProductSearchResponse,
  PurchaseOrderRequest,
  PurchaseOrderResponse,
  RecordCreditRequest,
  RecordPaymentRequest,
  RegisterStoreRequest,
  SaleResponse,
  SaleSummaryResponse,
  StockAdjustmentRequest,
  StockLevelResponse,
  StoreResponse,
  SupplierResponse,
  UpdateCustomerRequest,
  UpdateProductRequest,
  UpdateStoreRequest,
  UpdateSupplierRequest,
  VoiceDraftResponse,
  VoiceStatusResponse,
  WsTicketResponse,
} from '../types/api';

export const authApi = {
  languages: () =>
    apiRequest<LanguageOption[]>('/api/v1/auth/languages', {
      skipAuth: true,
      skipStoreHeader: true,
    }),
  register: (body: RegisterStoreRequest) =>
    apiRequest<AuthResponse>('/api/v1/auth/register', {
      method: 'POST',
      body,
      skipAuth: true,
      skipStoreHeader: true,
    }),
  login: (body: LoginRequest) =>
    apiRequest<AuthResponse>('/api/v1/auth/login', {
      method: 'POST',
      body,
      skipAuth: true,
      skipStoreHeader: true,
    }),
  me: (credentials?: { accessToken: string; storeId?: string | null }) =>
    apiRequest<StoreResponse>('/api/v1/auth/me', {
      headers: credentials
        ? {
            Authorization: `Bearer ${credentials.accessToken}`,
            ...(credentials.storeId ? { 'X-Store-Id': credentials.storeId } : {}),
          }
        : undefined,
    }),
  logout: (credentials?: { accessToken: string; storeId?: string | null }) =>
    apiRequest<LogoutResponse>('/api/v1/auth/logout', {
      method: 'POST',
      skipStoreHeader: !credentials?.storeId,
      headers: credentials
        ? {
            Authorization: `Bearer ${credentials.accessToken}`,
            ...(credentials.storeId ? { 'X-Store-Id': credentials.storeId } : {}),
          }
        : undefined,
    }),
  createVoiceWsTicket: () =>
    apiRequest<WsTicketResponse>('/api/v1/auth/ws-ticket', {
      method: 'POST',
    }),
};

export const storeApi = {
  getCurrent: () => apiRequest<StoreResponse>('/api/v1/stores/current'),
  updateCurrent: (body: UpdateStoreRequest) =>
    apiRequest<StoreResponse>('/api/v1/stores/current', { method: 'PUT', body }),
};

export const productApi = {
  list: (page = 0, size = 50) =>
    apiRequest<PageResponse<ProductResponse>>(`/api/v1/products?page=${page}&size=${size}`),
  search: (query: string) =>
    apiRequest<ProductSearchResponse>(`/api/v1/products/search?q=${encodeURIComponent(query)}`),
  getById: (id: string) => apiRequest<ProductResponse>(`/api/v1/products/${id}`),
  getStock: (id: string) => apiRequest<StockLevelResponse>(`/api/v1/products/${id}/stock`),
  listLowStock: () => apiRequest<ProductResponse[]>('/api/v1/products/low-stock'),
  outOfStock: () => apiRequest<ProductResponse[]>('/api/v1/products/out-of-stock'),
  create: (body: CreateProductRequest) =>
    apiRequest<ProductResponse>('/api/v1/products', { method: 'POST', body }),
  update: (id: string, body: UpdateProductRequest) =>
    apiRequest<ProductResponse>(`/api/v1/products/${id}`, { method: 'PUT', body }),
  adjustStock: (id: string, body: StockAdjustmentRequest) =>
    apiRequest<ProductResponse>(`/api/v1/products/${id}/stock-adjustments`, { method: 'POST', body }),
};

export const salesApi = {
  list: (params?: {
    paymentMode?: string;
    status?: string;
    from?: string;
    to?: string;
    page?: number;
    size?: number;
  }) => {
    const sp = new URLSearchParams();
    if (params?.paymentMode) sp.set('paymentMode', params.paymentMode);
    if (params?.status) sp.set('status', params.status);
    if (params?.from) sp.set('from', params.from);
    if (params?.to) sp.set('to', params.to);
    sp.set('page', String(params?.page ?? 0));
    sp.set('size', String(params?.size ?? 20));
    return apiRequest<PageResponse<SaleResponse>>(`/api/v1/sales?${sp.toString()}`);
  },
  recent: (limit = 10) => apiRequest<SaleResponse[]>(`/api/v1/sales/recent?limit=${limit}`),
  summary: (options?: { scope?: 'TODAY' | 'TOTAL'; from?: string; to?: string; tz?: string }) => {
    const sp = new URLSearchParams();
    if (options?.scope) sp.set('scope', options.scope);
    if (options?.from) sp.set('from', options.from);
    if (options?.to) sp.set('to', options.to);
    if (options?.tz) sp.set('tz', options.tz);
    const qs = sp.toString();
    return apiRequest<SaleSummaryResponse>(`/api/v1/sales/summary${qs ? `?${qs}` : ''}`);
  },
  getById: (id: string) => apiRequest<SaleResponse>(`/api/v1/sales/${id}`),
  create: (body: CreateSaleRequest, idempotencyKey: string) =>
    apiRequest<SaleResponse>('/api/v1/sales', {
      method: 'POST',
      body: { ...body, idempotencyKey },
      idempotencyKey,
    }),
  cancel: (saleId: string, body: CancelSaleRequest, idempotencyKey: string) =>
    apiRequest<CancelSaleResponse>(`/api/v1/sales/${saleId}/cancel`, {
      method: 'POST',
      body: { ...body, idempotencyKey },
      idempotencyKey,
    }),
};

export const udhaarApi = {
  listCustomers: (page = 0, size = 50) =>
    apiRequest<PageResponse<CustomerResponse>>(`/api/v1/customers?page=${page}&size=${size}`),
  searchCustomers: (query: string) =>
    apiRequest<CustomerResponse[]>(`/api/v1/customers/search?q=${encodeURIComponent(query)}`),
  getCustomer: (id: string) => apiRequest<CustomerResponse>(`/api/v1/customers/${id}`),
  createCustomer: (body: CreateCustomerRequest) =>
    apiRequest<CustomerResponse>('/api/v1/customers', { method: 'POST', body }),
  updateCustomer: (id: string, body: UpdateCustomerRequest) =>
    apiRequest<CustomerResponse>(`/api/v1/customers/${id}`, { method: 'PUT', body }),
  getBalance: (id: string) => apiRequest<BalanceResponse>(`/api/v1/customers/${id}/balance`),
  getLedger: (id: string, page = 0, size = 50) =>
    apiRequest<PageResponse<LedgerEntryResponse>>(`/api/v1/customers/${id}/ledger?page=${page}&size=${size}`),
  recentPayments: (limit = 10) =>
    apiRequest<LedgerEntryResponse[]>(`/api/v1/customers/payments/recent?limit=${limit}`),
  recordCredit: (customerId: string, body: RecordCreditRequest, idempotencyKey: string) =>
    apiRequest<CreditResponse>(`/api/v1/customers/${customerId}/credits`, {
      method: 'POST',
      body: { ...body, idempotencyKey },
      idempotencyKey,
    }),
  recordPayment: (customerId: string, body: RecordPaymentRequest, idempotencyKey: string) =>
    apiRequest<PaymentReceiptResponse>(`/api/v1/customers/${customerId}/payments`, {
      method: 'POST',
      body: { ...body, idempotencyKey },
      idempotencyKey,
    }),
};

export const supplierApi = {
  list: () => apiRequest<SupplierResponse[]>('/api/v1/suppliers'),
  search: (query: string) =>
    apiRequest<SupplierResponse[]>(`/api/v1/suppliers/search?q=${encodeURIComponent(query)}`),
  getById: (id: string) => apiRequest<SupplierResponse>(`/api/v1/suppliers/${id}`),
  create: (body: CreateSupplierRequest) =>
    apiRequest<SupplierResponse>('/api/v1/suppliers', { method: 'POST', body }),
  update: (id: string, body: UpdateSupplierRequest) =>
    apiRequest<SupplierResponse>(`/api/v1/suppliers/${id}`, { method: 'PUT', body }),
};

export const purchaseOrderApi = {
  list: (status?: string, page = 0, size = 50) => {
    const sp = new URLSearchParams();
    if (status) sp.set('status', status);
    sp.set('page', String(page));
    sp.set('size', String(size));
    return apiRequest<PageResponse<PurchaseOrderResponse>>(`/api/v1/purchase-orders?${sp.toString()}`);
  },
  getById: (id: string) => apiRequest<PurchaseOrderResponse>(`/api/v1/purchase-orders/${id}`),
  create: (body: PurchaseOrderRequest, idempotencyKey?: string) =>
    apiRequest<PurchaseOrderResponse>('/api/v1/purchase-orders', {
      method: 'POST',
      body,
      idempotencyKey,
    }),
  update: (id: string, body: PurchaseOrderRequest) =>
    apiRequest<PurchaseOrderResponse>(`/api/v1/purchase-orders/${id}`, { method: 'PUT', body }),
  submit: (id: string) =>
    apiRequest<PurchaseOrderResponse>(`/api/v1/purchase-orders/${id}/submit`, { method: 'POST' }),
  cancel: (id: string) =>
    apiRequest<PurchaseOrderResponse>(`/api/v1/purchase-orders/${id}/cancel`, { method: 'POST' }),
};

export const approvalApi = {
  list: (status = 'PENDING') =>
    apiRequest<ApprovalResponse[]>(`/api/v1/approvals?status=${encodeURIComponent(status)}`),
  getById: (id: string) => apiRequest<ApprovalResponse>(`/api/v1/approvals/${id}`),
  approve: (id: string, reason?: string, headers?: Record<string, string>) =>
    apiRequest<ApprovalResponse>(`/api/v1/approvals/${id}/approve`, {
      method: 'POST',
      body: reason ? { reason } : {},
      headers,
    }),
  reject: (id: string, reason: string, headers?: Record<string, string>) =>
    apiRequest<ApprovalResponse>(`/api/v1/approvals/${id}/reject`, {
      method: 'POST',
      body: { reason },
      headers,
    }),
};

export const activityApi = {
  list: (params?: { actionType?: string; entityType?: string; page?: number; size?: number }) => {
    const sp = new URLSearchParams();
    if (params?.actionType) sp.set('actionType', params.actionType);
    if (params?.entityType) sp.set('entityType', params.entityType);
    sp.set('page', String(params?.page ?? 0));
    sp.set('size', String(params?.size ?? 30));
    return apiRequest<PageResponse<ActivityLogResponse>>(`/api/v1/activity?${sp.toString()}`);
  },
  getAiTelemetry: () => apiRequest<AiTelemetrySummaryResponse>('/api/v1/activity/ai-telemetry'),
};

export const voiceApi = {
  getStatus: () => apiRequest<VoiceStatusResponse>('/api/v1/voice/status'),
  listPendingDrafts: () => apiRequest<VoiceDraftResponse[]>('/api/v1/voice/drafts/pending'),
  getDraft: (draftId: string) => apiRequest<VoiceDraftResponse>(`/api/v1/voice/drafts/${draftId}`),
  selectProduct: (draftId: string, body: { productId: string; quantity?: number; paymentMode?: string }) =>
    apiRequest<VoiceDraftResponse>(`/api/v1/voice/drafts/${draftId}/select-product`, {
      method: 'POST',
      body,
    }),
  confirmResult: (
    draftId: string,
    body: { status: string; persistedEntityId?: string; summary?: string; endToEndLatencyMs?: number }
  ) =>
    apiRequest<VoiceDraftResponse>(`/api/v1/voice/drafts/${draftId}/confirm-result`, {
      method: 'POST',
      body,
    }),
  cancelDraft: (draftId: string, reason?: string) =>
    apiRequest<VoiceDraftResponse>(`/api/v1/voice/drafts/${draftId}/cancel`, {
      method: 'POST',
      body: reason ? { reason } : {},
    }),
};
