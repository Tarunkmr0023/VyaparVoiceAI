export interface ApiErrorPayload {
  errorCode: string;
  message: string;
  details?: Record<string, string>;
  correlationId?: string;
  timestamp?: string;
}

export interface LanguageOption {
  code: string;
  label: string;
}

export interface PageResponse<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}

export interface StoreResponse {
  id: string;
  name: string;
  ownerName: string;
  loginEmail?: string | null;
  preferredLanguage: 'hi' | 'hinglish' | 'en' | string;
  poApprovalLimitInr: number;
  defaultCreditLimitInr: number;
  poConfirmationPolicy: 'CONFIRM_WITHIN_LIMIT' | 'REQUIRE_APPROVAL' | string;
  createdAt: string;
  updatedAt: string;
}

export interface RegisterStoreRequest {
  storeName: string;
  ownerName: string;
  email: string;
  password: string;
  preferredLanguage?: string;
  poApprovalLimitInr?: number;
  defaultCreditLimitInr?: number;
  poConfirmationPolicy?: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresInSeconds: number;
  expiresAt: string;
  store: StoreResponse;
}

export interface LogoutResponse {
  loggedOut: boolean;
  message: string;
}

export interface WsTicketResponse {
  ticket: string;
  expiresInSeconds: number;
  storeId: string;
}

export interface UpdateStoreRequest {
  name: string;
  ownerName: string;
  preferredLanguage: string;
  poApprovalLimitInr: number;
  defaultCreditLimitInr: number;
  poConfirmationPolicy: string;
}

export interface ProductResponse {
  id: string;
  storeId: string;
  sku: string;
  name: string;
  category: string | null;
  unitLabel: string;
  unitPriceInr: number;
  stockQty: number;
  reorderLevel: number;
  lowStock: boolean;
  aliases: string[];
  updatedAt: string;
}

export interface ProductSearchResponse {
  query: string;
  matchCount: number;
  requiresClarification: boolean;
  matches: ProductResponse[];
}

export interface StockLevelResponse {
  productId: string;
  sku: string;
  name: string;
  stockQty: number;
  reorderLevel: number;
  lowStock: boolean;
  unitLabel: string;
}

export interface CreateProductRequest {
  sku: string;
  name: string;
  category?: string;
  unitLabel: string;
  unitPriceInr: number;
  stockQty: number;
  reorderLevel: number;
  aliases?: string[];
}

export interface UpdateProductRequest {
  sku: string;
  name: string;
  category?: string;
  unitLabel: string;
  unitPriceInr: number;
  reorderLevel: number;
  aliases?: string[];
}

export interface StockAdjustmentRequest {
  quantityDelta: number;
  reason: string;
}

export interface SaleItemRequest {
  productId?: string;
  sku?: string;
  quantity: number;
}

export interface CreateSaleRequest {
  customerId?: string;
  customerLabel?: string;
  paymentMode: 'CASH' | 'UPI' | 'UDHAAR';
  channel?: 'QUICK_BILL' | 'POS' | 'VOICE';
  idempotencyKey?: string;
  items: SaleItemRequest[];
}

export interface SaleItemResponse {
  id: string;
  productId: string;
  productName: string;
  quantity: number;
  unitPriceInr: number;
  lineTotalInr: number;
}

export interface SaleResponse {
  id: string;
  storeId: string;
  billNumber: string;
  customerId: string | null;
  customerLabel: string;
  paymentMode: string;
  channel: string;
  totalAmountInr: number;
  status: 'COMPLETED' | 'PENDING_APPROVAL' | 'REJECTED' | 'CANCELLED' | string;
  approvalRequestId: string | null;
  items: SaleItemResponse[];
  createdAt: string;
  duplicateReplay: boolean;
  cancelledAt?: string | null;
  cancelledBy?: string | null;
  cancellationReason?: string | null;
}

export interface CancelSaleRequest {
  reason: string;
  idempotencyKey?: string;
}

export interface CancelSaleResponse {
  sale: SaleResponse;
  stockRestored: boolean;
  restoredUnitsCount: number;
  creditReversedInr: number;
  excessPaidSettlementInr: number;
  settlementNote: string;
  duplicateReplay: boolean;
}

export interface SaleSummaryResponse {
  completedSalesCount: number;
  completedSalesTotalInr: number;
  upiCompletedTotalInr: number;
  cashCompletedTotalInr: number;
  udhaarCompletedTotalInr: number;
  pendingApprovalCreditCount: number;
  pendingApprovalCreditTotalInr: number;
  udhaarPaymentsCollectedInr: number;
  outstandingUdhaarTotalInr: number;
  moneyCollectedTotalInr: number;
  cancelledSalesCount?: number;
  cancelledSalesTotalInr?: number;
}

export interface CustomerResponse {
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
}

export interface BalanceResponse {
  customerId: string;
  customerName: string;
  shopName: string | null;
  currentBalanceInr: number;
  ledgerComputedBalanceInr: number;
  creditLimitInr: number;
  availableCreditInr: number;
  reconciled: boolean;
}

export interface LedgerEntryResponse {
  id: string;
  storeId: string;
  customerId: string;
  entryType: 'CREDIT' | 'PAYMENT' | string;
  amountInr: number;
  balanceAfterInr: number;
  paymentMode: string | null;
  saleId: string | null;
  note: string | null;
  createdAt: string;
}

export interface CreateCustomerRequest {
  name: string;
  shopName?: string;
  phone?: string;
  creditLimitInr?: number;
}

export interface UpdateCustomerRequest {
  name: string;
  shopName?: string;
  phone?: string;
  creditLimitInr: number;
}

export interface RecordCreditRequest {
  amountInr: number;
  note?: string;
  idempotencyKey?: string;
}

export interface RecordPaymentRequest {
  amountInr: number;
  paymentMode?: 'CASH' | 'UPI' | 'BANK_TRANSFER';
  note?: string;
  idempotencyKey?: string;
}

export interface PaymentReceiptResponse {
  transactionId: string;
  customerId: string;
  customerName: string;
  shopName: string | null;
  previousOutstanding: number;
  paymentAmount: number;
  remainingOutstanding: number;
  paymentMode: string;
  createdAt: string;
  duplicateReplay: boolean;
}

export interface CreditResponse {
  status: 'COMPLETED' | 'PENDING_APPROVAL' | string;
  transactionId: string | null;
  approvalRequestId: string | null;
  customerId: string;
  customerName: string;
  previousOutstanding: number;
  creditAmount: number;
  remainingOutstanding: number;
  creditLimitInr: number;
  createdAt: string;
}

export interface SupplierResponse {
  id: string;
  storeId: string;
  name: string;
  contactName: string | null;
  phone: string | null;
  gstin: string | null;
  address: string | null;
}

export interface CreateSupplierRequest {
  name: string;
  contactName?: string;
  phone?: string;
  gstin?: string;
  address?: string;
}

export interface UpdateSupplierRequest {
  name: string;
  contactName?: string;
  phone?: string;
  gstin?: string;
  address?: string;
}

export interface PurchaseOrderItemRequest {
  productId: string;
  quantity: number;
  estimatedUnitCostInr?: number;
}

export interface PurchaseOrderRequest {
  supplierId: string;
  sourceTranscript?: string;
  items: PurchaseOrderItemRequest[];
}

export interface PurchaseOrderItemResponse {
  id: string;
  productId: string | null;
  productName: string;
  quantity: number;
  estimatedUnitCostInr: number;
  lineTotalInr: number;
}

export interface PurchaseOrderResponse {
  id: string;
  storeId: string;
  poNumber: string;
  supplierId: string | null;
  supplierName: string;
  status: 'DRAFT' | 'PENDING_APPROVAL' | 'CONFIRMED' | 'APPROVED' | 'REJECTED' | 'CANCELLED' | string;
  estimatedTotalInr: number;
  approvalRequestId: string | null;
  approvedBy: string | null;
  approvedAt: string | null;
  rejectionReason: string | null;
  sourceTranscript: string | null;
  items: PurchaseOrderItemResponse[];
  createdAt: string;
  updatedAt: string;
  duplicateReplay?: boolean;
}

export interface ApprovalResponse {
  id: string;
  storeId: string;
  requestType: 'PURCHASE_ORDER' | 'CREDIT_LIMIT_OVERRIDE' | string;
  referenceId: string;
  title: string;
  subtitle: string | null;
  amountInr: number;
  limitInr: number;
  voiceTranscript: string | null;
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED' | string;
  decidedBy: string | null;
  decisionReason: string | null;
  decidedAt: string | null;
  createdAt: string;
}

export interface ActivityLogResponse {
  id: string;
  storeId: string;
  actionType: string;
  entityType: string;
  entityId: string | null;
  actor: string;
  source: string;
  correlationId: string | null;
  status: string;
  summary: string;
  createdAt: string;
}

export interface VoiceStatusResponse {
  geminiConfigured: boolean;
  modelId: string;
  inputSampleRateHz: number;
  outputSampleRateHz: number;
  wsPath: string;
}

export interface VoiceDraftResponse {
  id: string;
  storeId: string;
  actionType: string;
  language: string;
  rawTranscript: string;
  status: string;
  structuredPayload: Record<string, unknown>;
  clarificationOptions: ProductResponse[];
  createdAt: string;
}

export interface VoiceServerEvent {
  type:
    | 'session_started'
    | 'session_ready'
    | 'audio_output'
    | 'user_transcript'
    | 'assistant_transcript'
    | 'tool_execution_started'
    | 'tool_execution_completed'
    | 'clarification_required'
    | 'transaction_draft_ready'
    | 'draft_cancelled'
    | 'session_interrupted'
    | 'telemetry_update'
    | 'processing_status'
    | 'session_ended'
    | 'error';
  sessionId?: string;
  modelId?: string;
  storeName?: string;
  text?: string;
  isFinal?: boolean;
  data?: string;
  sampleRate?: number;
  callId?: string;
  toolName?: string;
  status?: string;
  latencyMs?: number;
  summary?: string;
  draftId?: string;
  query?: string;
  requestedQuantity?: number;
  actionType?: string;
  matches?: ProductResponse[];
  proposal?: ProposedTransaction;
  usageAvailable?: boolean;
  modalityBreakdownAvailable?: boolean;
  inputTokens?: number | null;
  outputTokens?: number | null;
  totalTokens?: number | null;
  textInputTokens?: number | null;
  audioInputTokens?: number | null;
  textOutputTokens?: number | null;
  audioOutputTokens?: number | null;
  thinkingTokens?: number | null;
  cachedTokens?: number | null;
  toolUsePromptTokens?: number | null;
  unclassifiedTokens?: number | null;
  costEstimateAvailable?: boolean;
  costEstimateType?: 'EXACT' | 'RANGE' | 'UNAVAILABLE' | string;
  estimatedCostInr?: number | null;
  estimatedCostLowerInr?: number | null;
  estimatedCostUpperInr?: number | null;
  firstResponseLatencyMs?: number | null;
  sessionDurationMs?: number | null;
  errorCode?: string;
  message?: string;
  recoverable?: boolean;
  timestamp?: string;
}

export interface AiTelemetryLogResponse {
  id: string;
  storeId: string;
  sessionId: string | null;
  modelId: string | null;
  actionType: string;
  summaryTitle: string;
  language: string;
  transcript: string | null;
  status: string;
  errorMessage: string | null;
  latencyMs: number | null;
  sessionDurationMs: number | null;
  firstResponseLatencyMs: number | null;
  toolLatencyMs: number | null;
  endToEndLatencyMs: number | null;
  inputTokens: number | null;
  outputTokens: number | null;
  totalTokens: number | null;
  textInputTokens: number | null;
  audioInputTokens: number | null;
  textOutputTokens: number | null;
  audioOutputTokens: number | null;
  thinkingTokens: number | null;
  cachedTokens: number | null;
  toolUsePromptTokens: number | null;
  unclassifiedTokens: number | null;
  isAiAction: boolean;
  turnDiagnosticsJson: string | null;
  modalityBreakdownAvailable: boolean;
  usageAvailable: boolean;
  costIsEstimated: boolean;
  costEstimateAvailable: boolean;
  costEstimateType: 'EXACT' | 'RANGE' | 'UNAVAILABLE' | string;
  estimatedCostInr: number | null;
  estimatedCostLowerInr: number | null;
  estimatedCostUpperInr: number | null;
  createdAt: string;
}

export interface AiTelemetrySummaryResponse {
  geminiConfigured: boolean;
  configuredModelId: string;
  totalActions: number;
  nonAiEventCount: number;
  successCount: number;
  failedCount: number;
  usageAvailableCount: number;
  modalityBreakdownAvailableCount: number;
  measuredAvgFirstResponseLatencyMs: number | null;
  measuredAvgToolLatencyMs: number | null;
  measuredAvgEndToEndLatencyMs: number | null;
  totalInputTokens: number | null;
  totalOutputTokens: number | null;
  totalTokens: number | null;
  totalTextInputTokens: number | null;
  totalAudioInputTokens: number | null;
  totalTextOutputTokens: number | null;
  totalAudioOutputTokens: number | null;
  totalThinkingTokens: number | null;
  totalCachedTokens: number | null;
  totalToolUsePromptTokens: number | null;
  totalUnclassifiedTokens: number | null;
  costEstimateAvailable: boolean;
  costEstimateType: 'EXACT' | 'RANGE' | 'UNAVAILABLE' | string;
  estimatedTotalCostInr: number | null;
  estimatedCostLowerInr: number | null;
  estimatedCostUpperInr: number | null;
  pricingRates: {
    textInputUsdPer1mTokens: number;
    audioInputUsdPer1mTokens: number;
    textOutputUsdPer1mTokens: number;
    audioOutputUsdPer1mTokens: number;
    usdToInr: number;
    usdToInrIsConfigurableAssumption: boolean;
    billingTier: string;
    pricingSourceNote: string;
  };
  recentLogs: AiTelemetryLogResponse[];
}

export type ProposedTransaction =
  | {
      kind: 'SALE';
      draftId?: string;
      idempotencyKey: string;
      sourceLabel: string;
      customerId?: string;
      customerLabel: string;
      paymentMode: 'CASH' | 'UPI' | 'UDHAAR';
      items: Array<{
        productId: string;
        sku: string;
        productName: string;
        unitLabel: string;
        quantity: number;
        unitPriceInr: number;
      }>;
      estimatedTotalInr: number;
      requiresOwnerApproval?: boolean;
      returnTo: string;
    }
  | {
      kind: 'PAYMENT';
      draftId?: string;
      idempotencyKey: string;
      sourceLabel: string;
      customerId: string;
      customerName: string;
      shopName: string | null;
      previousOutstanding: number;
      paymentAmount: number;
      paymentMode: 'CASH' | 'UPI' | 'BANK_TRANSFER';
      note?: string;
      returnTo: string;
    }
  | {
      kind: 'CREDIT';
      draftId?: string;
      idempotencyKey: string;
      sourceLabel: string;
      customerId: string;
      customerName: string;
      shopName: string | null;
      previousOutstanding: number;
      creditLimitInr: number;
      creditAmount: number;
      requiresOwnerApproval?: boolean;
      note?: string;
      returnTo: string;
    }
  | {
      kind: 'STOCK_ADJUSTMENT';
      draftId?: string;
      sourceLabel: string;
      productId: string;
      sku: string;
      productName: string;
      unitLabel: string;
      currentStockQty: number;
      quantityDelta: number;
      projectedStockQty: number;
      reason: string;
      returnTo: string;
    }
  | {
      kind: 'PURCHASE_ORDER';
      draftId?: string;
      idempotencyKey?: string;
      sourceLabel: string;
      supplierId: string;
      supplierName: string;
      items: Array<{
        productId: string;
        productName: string;
        quantity: number;
        estimatedUnitCostInr: number;
      }>;
      estimatedTotalInr: number;
      requiresOwnerApproval?: boolean;
      sourceTranscript?: string;
      returnTo: string;
    }
  | {
      kind: 'CREATE_PRODUCT';
      draftId?: string;
      sourceLabel: string;
      sku: string;
      name: string;
      category?: string | null;
      unitLabel: string;
      unitPriceInr: number;
      stockQty: number;
      reorderLevel: number;
      aliases?: string[];
      returnTo: string;
    }
  | {
      kind: 'UPDATE_PRODUCT';
      draftId?: string;
      sourceLabel: string;
      productId: string;
      previousName?: string;
      previousPriceInr?: number;
      sku: string;
      name: string;
      category?: string | null;
      unitLabel: string;
      unitPriceInr: number;
      reorderLevel: number;
      aliases?: string[];
      returnTo: string;
    }
  | {
      kind: 'CREATE_CUSTOMER';
      draftId?: string;
      sourceLabel: string;
      name: string;
      shopName?: string | null;
      phone?: string | null;
      creditLimitInr: number;
      returnTo: string;
    }
  | {
      kind: 'UPDATE_CUSTOMER';
      draftId?: string;
      sourceLabel: string;
      customerId: string;
      previousName?: string;
      previousCreditLimitInr?: number;
      name: string;
      shopName?: string | null;
      phone?: string | null;
      creditLimitInr: number;
      returnTo: string;
    }
  | {
      kind: 'CREATE_SUPPLIER';
      draftId?: string;
      sourceLabel: string;
      name: string;
      contactName?: string | null;
      phone?: string | null;
      gstin?: string | null;
      address?: string | null;
      returnTo: string;
    }
  | {
      kind: 'CANCEL_SALE';
      draftId?: string;
      idempotencyKey: string;
      sourceLabel: string;
      saleId: string;
      billNumber: string;
      customerLabel: string;
      paymentMode: string;
      totalAmountInr: number;
      reason: string;
      items?: Array<{
        productId: string;
        productName: string;
        quantity: number;
        lineTotalInr: number;
      }>;
      returnTo: string;
    }
  | {
      kind: 'APPROVAL_DECISION';
      draftId?: string;
      sourceLabel: string;
      approvalId: string;
      requestType: string;
      referenceId: string;
      title: string;
      subtitle?: string | null;
      amountInr?: number | null;
      decision: 'APPROVE' | 'REJECT';
      reason?: string | null;
      returnTo: string;
    };
