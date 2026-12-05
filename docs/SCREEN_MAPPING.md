# VyaparVoice AI — Screen-to-Module Mapping

> Maps all **13 application routes** configured in `frontend/src/app/App.tsx` to React feature components, shared layout/UI components, and live Spring Boot REST & WebSocket APIs.

---

## 1. Screen Inventory & React Route Mapping

| # | Screen Title | Route | React Page Component | Bottom Nav | Auth | Primary Role |
| :-: | :--- | :--- | :--- | :-: | :-: | :--- |
| 1 | **Store Login** | `/login` | `LoginPage` | No | Public | Email/password sign-in returning JWT + store profile |
| 2 | **Store Registration** | `/register` | `RegisterPage` | No | Public | Create new store account with credentials & thresholds |
| 3 | **Home Dashboard** | `/` | `HomeDashboardPage` | Yes (`Home`) | Protected | KPI summary, hero voice launcher, approvals & recent activity |
| 4 | **Store Setup** | `/setup` | `StoreSetupPage` | No | Protected | Edit store name, owner name, language, PO & credit thresholds, logout |
| 5 | **Voice Assistant** | `/voice` | `VoiceAssistantPage` | No | Protected | Live Gemini WebSocket (`16kHz` PCM / Hinglish text), barge-in, pending drafts |
| 6 | **Product Clarification** | `/voice/clarify` | `ProductClarificationPage` | No | Protected | Disambiguate multi-variant voice product matches before staging |
| 7 | **Transaction Confirmation** | `/voice/confirm` | `TransactionConfirmationPage` | No | Protected | Mandatory human review & idempotent commit for voice/manual proposals |
| 8 | **Inventory** | `/inventory` | `InventoryPage` | Yes (`Stock`) | Protected | Search, `All Items` / `Low Stock` / `Out of Stock` tabs, add/edit product, adjust stock |
| 9 | **Sales** | `/sales` | `SalesPage` | Yes (`Sales`) | Protected | Quick Bill creation, collections summary, sales history & sale reversal |
| 10 | **Udhaar Ledger** | `/udhaar` | `UdhaarLedgerPage` | Yes (`Udhaar`) | Protected | Add/edit customers, search khata, record credits/payments, immutable ledger |
| 11 | **Purchase Orders** | `/purchase-orders` | `PurchaseOrdersPage` | No | Protected | Add suppliers, create/edit/submit/cancel draft POs with approval threshold |
| 12 | **Approval Center** | `/approvals` | `ApprovalCenterPage` | No | Protected | Owner approve/reject workflow for high-value POs & credit overrides |
| 13 | **Activity & AI Analytics** | `/activity` | `ActivityAnalyticsPage` | No | Protected | Audit logs, Gemini token/modality breakdown, latency & estimated INR cost |

---

## 2. Detailed Screen Breakdown

### 1. Store Login (`/login` → `LoginPage`)
- **UI Elements:** Store email & password form, validation & expired-session alert banner, sign-in CTA, link to `/register` preserving intended post-login destination.
- **Backend API:** `POST /api/v1/auth/login`

### 2. Store Registration (`/register` → `RegisterPage`)
- **UI Elements:** Store name, owner name, login email, password, language preference, optional default thresholds; redirects cleanly into the authenticated workspace upon creation.
- **Backend API:** `POST /api/v1/auth/register`

### 3. Home Dashboard (`/` → `HomeDashboardPage`)
- **UI Elements:** Sticky store bar (`AppShell`), hero **VyaparVoice Assistant** teal card (`Start Live Voice` / `Tap to Speak`, quick prompt chips, link to `/activity`), 2×2 KPI summary grid (`Today's Sales`, `Pending Udhaar`, `Stock Alerts`, `Purchase Orders`), pending approvals callout, and recent store activity preview.
- **Backend APIs:** `GET /api/v1/stores/current`, `GET /api/v1/approvals?status=PENDING`, `GET /api/v1/sales/summary`, `GET /api/v1/products/low-stock`, `GET /api/v1/purchase-orders`, `GET /api/v1/activity`

### 4. Store Setup (`/setup` → `StoreSetupPage`)
- **UI Elements:** Edit store name, owner name, preferred voice language (`hi`, `hinglish`, `en`), `poApprovalLimitInr`, `defaultCreditLimitInr`, `poConfirmationPolicy`, plus account logout trigger.
- **Backend APIs:** `GET /api/v1/stores/current`, `PUT /api/v1/stores/current`, `POST /api/v1/auth/logout`

### 5. Voice Assistant (`/voice` → `VoiceAssistantPage`)
- **UI Elements:** Pinned live pipeline indicator (`Listening`, `Thinking`, `Speaking`, `Waiting for Confirmation`), processing status + elapsed timer, independently scrolling conversation transcript stream, tool execution progress badges, inline staged draft/clarification recovery cards, mic toggle + `Interrupt` button, Hinglish/Hindi/English selector, text fallback input, and session token/cost summary.
- **Voice & Gemini Integration:** Acquires single-use WS ticket, streams `16 kHz` PCM frames with `VoiceAudioGate` (`800ms` hangover + `speech_ended`), plays `24 kHz` PCM audio via `PcmAudioPlayer`, and displays captions sourced from `outputTranscription`.
- **Backend APIs:** `GET /api/v1/voice/status`, `GET /api/v1/voice/drafts/pending`, `POST /api/v1/auth/ws-ticket`, `WS /api/v1/voice/live?ticket=...`

### 6. Product Clarification (`/voice/clarify` → `ProductClarificationPage`)
- **UI Elements:** Spoken transcript/query header, candidate variant cards (SKU, live stock, unit price) without auto-selection, quick variant selection CTA routing directly into confirmation.
- **Backend APIs:** `GET /api/v1/voice/drafts/{id}`, `GET /api/v1/products/search?q=...`, `POST /api/v1/voice/drafts/{id}/select-product`

### 7. Transaction Confirmation (`/voice/confirm` → `TransactionConfirmationPage`)
- **UI Elements:** Structured review card for `SALE`, `PAYMENT`, `CREDIT`, `STOCK_ADJUSTMENT`, or `PURCHASE_ORDER` proposals (with editable sale line quantities where applicable), explicit **Confirm** CTA committing with `Idempotency-Key`, read-only display if already confirmed/cancelled/escalated, and **Cancel Draft** CTA.
- **Backend APIs:** `GET /api/v1/voice/drafts/{id}`, `POST /api/v1/voice/drafts/{id}/confirm-result`, `POST /api/v1/voice/drafts/{id}/cancel`, plus respective commit endpoint (`POST /api/v1/sales`, `POST /api/v1/customers/{id}/payments`, `POST /api/v1/customers/{id}/credits`, `POST /api/v1/products/{id}/stock-adjustments`, or `POST /api/v1/purchase-orders` + `/submit`).

### 8. Inventory (`/inventory` → `InventoryPage`)
- **UI Elements:** Search bar (`Search products, SKU, or Hinglish alias`), segmented filter tabs (`All Items`, `Low Stock`, `Out of Stock` with count badges), pagination on `All Items`, `Add Item` form, selected product details panel with `Edit Product` form (without editable `stockQty`) and separate controlled `Adjust Stock` form.
- **Backend APIs:** `GET /api/v1/products`, `GET /api/v1/products/search?q=`, `GET /api/v1/products/low-stock`, `GET /api/v1/products/out-of-stock`, `GET /api/v1/products/{id}`, `GET /api/v1/products/{id}/stock`, `POST /api/v1/products`, `PUT /api/v1/products/{id}`, `POST /api/v1/products/{id}/stock-adjustments`

### 9. Sales (`/sales` → `SalesPage`)
- **UI Elements:** Quick Bill creator (multi-item product/qty builder, Walk-in or Udhaar customer selection, `CASH` / `UPI` / `UDHAAR` mode, idempotency protection), daily summary breakdown (`moneyCollectedTotalInr`, payment splits, pending approvals, reversed sales), status/mode filters, and audited **Cancel / Reverse Sale** workflow.
- **Backend APIs:** `GET /api/v1/sales/summary`, `GET /api/v1/sales`, `GET /api/v1/sales/recent`, `GET /api/v1/sales/{id}`, `POST /api/v1/sales`, `POST /api/v1/sales/{id}/cancel`

### 10. Udhaar Ledger (`/udhaar` → `UdhaarLedgerPage`)
- **UI Elements:** Pending udhaar summary, customer search, `+ Add Customer` & `Edit Customer` forms (never mutating `currentBalanceInr`), selected khata detail panel with ledger reconciliation badge, `Record Payment` / `Add Credit` entry forms, `Review in Confirmation Screen` handoff, and paginated immutable ledger history.
- **Backend APIs:** `GET /api/v1/customers`, `GET /api/v1/customers/search?q=`, `GET /api/v1/customers/payments/recent`, `POST /api/v1/customers`, `PUT /api/v1/customers/{id}`, `GET /api/v1/customers/{id}`, `GET /api/v1/customers/{id}/balance`, `GET /api/v1/customers/{id}/ledger`, `POST /api/v1/customers/{id}/credits`, `POST /api/v1/customers/{id}/payments`

### 11. Purchase Orders (`/purchase-orders` → `PurchaseOrdersPage`)
- **UI Elements:** Threshold notice (`approvalThreshold`), `+ Add Supplier` modal/form (auto-selecting newly created supplier in draft form), `+ New Draft` / `Edit Draft` multi-line PO form, status filter tabs (`ALL`, `DRAFT`, `PENDING_APPROVAL`, `CONFIRMED`, `APPROVED`, `REJECTED`, `CANCELLED`), idempotent submit & cancel actions.
- **Backend APIs:** `GET /api/v1/suppliers`, `POST /api/v1/suppliers`, `GET /api/v1/purchase-orders`, `POST /api/v1/purchase-orders`, `PUT /api/v1/purchase-orders/{id}`, `POST /api/v1/purchase-orders/{id}/submit`, `POST /api/v1/purchase-orders/{id}/cancel`

### 12. Approval Center (`/approvals` → `ApprovalCenterPage`)
- **UI Elements:** Pending / historical status tabs, approval cards for `PURCHASE_ORDER` and `CREDIT_LIMIT_OVERRIDE` requests displaying amount vs. limit and voice transcript context, owner-enforced **Approve** & **Reject** actions with optional/required decision reason.
- **Backend APIs:** `GET /api/v1/approvals?status=`, `GET /api/v1/approvals/{id}`, `POST /api/v1/approvals/{id}/approve`, `POST /api/v1/approvals/{id}/reject`

### 13. Activity & AI Analytics (`/activity` → `ActivityAnalyticsPage`)
- **UI Elements:** Measured AI session metrics (`totalActions`, success/failure counts, average first-response latency, tool latency, modality token counts, `EXACT` / `RANGE` / `UNAVAILABLE` estimated INR cost), pricing rates transparency panel, AI action telemetry history with per-turn diagnostics, and general store audit logs.
- **Backend APIs:** `GET /api/v1/activity`, `GET /api/v1/activity/ai-telemetry`

---

## 3. Shared Frontend Infrastructure & Components

| Component / Module | File Path (`frontend/src/...`) | Responsibility |
| :--- | :--- | :--- |
| `AppRoutes` / `App` | `app/App.tsx` | Route configuration, startup `VITE_API_BASE_URL` validation |
| `AuthContext` | `app/AuthContext.tsx` | JWT + store session state, tab-scoped `sessionStorage` restore (`/auth/me`), expiry timer |
| `StoreContext` | `app/StoreContext.tsx` | Active store metadata and pending approval badge count |
| `ProtectedRoute` | `components/ProtectedRoute.tsx` | Auth guard redirecting unauthenticated users cleanly to `/login` |
| `AppShell` | `components/layout/AppShell.tsx` | Responsive mobile `max-w-md` canvas + bottom nav / desktop rail navigation |
| `FlowHeader` | `components/layout/FlowHeader.tsx` | Focused flow header with back link, title, and optional right slot |
| `StateBanner` | `components/StateBanner.tsx` | `LoadingCard`, `ErrorBanner`, `SuccessBanner`, `EmptyStateCard` |
| `StatusBadge` | `components/StatusBadge.tsx` | Color-coded status pills (`neutral`, `primary`, `success`, `warning`, `error`) |
| `apiConfig` / `apiClient` | `config/apiConfig.ts`, `services/apiClient.ts` | Centralized REST/WS URL builders, Bearer + `X-Store-Id` injection, error mapping |
| `vyaparApi` | `services/vyaparApi.ts` | Typed REST client namespaces (`authApi`, `storeApi`, `productApi`, `salesApi`, `udhaarApi`, `supplierApi`, `purchaseOrderApi`, `approvalApi`, `activityApi`, `voiceApi`) |
| `voiceAudio` / `voiceSocket` | `services/voiceAudio.ts`, `services/voiceSocket.ts` | PCM16 mic capture, `VoiceAudioGate`, `PcmAudioPlayer`, authenticated WS ticket lifecycle |
