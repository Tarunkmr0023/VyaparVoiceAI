# VyaparVoice AI — Screen-to-Module Mapping

> Maps all **11 application screens** to React pages, reusable components, navigation flows, voice/confirmation requirements, and Spring Boot backend APIs.

---

## 1. Screen Inventory & React Route Mapping

| # | Screen Title | Route | React Page Component | Bottom Nav | Voice / Confirmation |
| :-: | :--- | :--- | :--- | :-: | :--- |
| 1 | **Login / Store Setup** | `/setup` | `StoreSetupPage` | No | Language preference setup (`hi` / `hinglish` / `en`) |
| 2 | **Home Dashboard** | `/` | `HomeDashboardPage` | Yes (`Home`) | Hero mic launcher + quick Hinglish voice prompts |
| 3 | **Voice Assistant** | `/voice` | `VoiceAssistantPage` | No | **Primary Live Voice** (Gemini Live + barge-in) |
| 4 | **Product Clarification** | `/voice/clarify` | `ProductClarificationPage` | No | **Voice + Tap Disambiguation** |
| 5 | **Transaction Confirmation** | `/voice/confirm` | `TransactionConfirmationPage` | No | **Mandatory Human Confirmation** before DB write |
| 6 | **Inventory** | `/inventory` | `InventoryPage` | Yes (`Stock`) | Search + Low-stock filter; links to PO reorder |
| 7 | **Sales** | `/sales` | `SalesPage` | Yes (`Sales`) | Voice "New Bill" shortcut (`/voice?intent=sale`) |
| 8 | **Udhaar Ledger** | `/udhaar` | `UdhaarLedgerPage` | Yes (`Udhaar`) | Voice "Record Payment", tap confirm, WhatsApp reminder |
| 9 | **Purchase Orders** | `/purchase-orders` | `PurchaseOrdersPage` | No | Voice mic shortcut + draft placement / approval link |
| 10 | **Approval Center** | `/approvals` | `ApprovalCenterPage` | No | **Mandatory Owner Approval** (high-value PO / credit override) |
| 11 | **Activity & Analytics** | `/activity` | `ActivityAnalyticsPage` | No | Displays AI Actions, Latency, Cost & Unit Economics |

---

## 2. Detailed Screen Breakdown

### 1. Login / Store Setup (`StoreSetupPage`)
- **UI Elements:** Brand header (`graphic_eq` + `VyaparVoice AI`), Store Setup card with `Store name` input, `Owner name` input, 3-option segmented language selector (`हिंदी`, `Hinglish`, `English`), `Load sample store data` toggle/banner (`42 products, 9 udhaar accounts, 2 POs`), primary CTA `Open Store Dashboard`.
- **Navigation:** Submits setup and navigates to `/` (`HomeDashboardPage`). Also reachable by tapping the language pill in the top header of main screens.
- **Backend APIs:**
  - `GET /api/v1/store` (check if store is already initialized)
  - `POST /api/v1/store/setup` (create/update store profile, owner name, preferred voice language, optionally seed sample dataset on explicit user selection)

### 2. Home Dashboard (`HomeDashboardPage`)
- **UI Elements:**
  - Shared top bar (store name, greeting `Namaste, {ownerName}`, language pill → `/setup`, bell badge with pending approval count → `/approvals`).
  - Hero `VyaparVoice Assistant` teal card with `insights` button (→ `/activity`), inverted pill `Tap to Speak (Bolna Shuru Karein)` (→ `/voice`), and quick-start prompt chips (`"Sharma ji ne ₹500 diye"`, `"2kg Aashirvaad Atta becha"`).
  - 2×2 KPI summary grid:
    - `Today's Sales` → `/sales`
    - `Pending Udhaar` → `/udhaar`
    - `Stock Alerts` → `/inventory?filter=low`
    - `Purchase Orders` → `/purchase-orders`
  - `Needs Your Attention` section: `Approvals Pending` interactive card (→ `/approvals`) + `Last Voice Action` status card (→ `/voice/confirm` or action detail).
  - 5-item fixed bottom navigation bar.
- **Backend APIs:**
  - `GET /api/v1/dashboard/summary` (aggregated real DB metrics: today's sales total & bill count, total pending udhaar & customer count, low-stock item count, draft PO count & estimated total, pending approvals count, latest voice action log).

### 3. Voice Assistant (`VoiceAssistantPage`)
- **UI Elements:**
  - Top bar: back button (→ `/`), live connection & latency badge (`Online • ~140ms`), language switcher (`translate Hinglish`).
  - Live voice state indicator tabs/pills (`Listening`, `Thinking`, `Speaking`, `Interrupted`).
  - Conversation transcript stream:
    - Shopkeeper speech bubble
    - AI assistant card with `Review structured summary` link (→ `/voice/confirm`)
    - Inline recorded confirmation pill (`check_circle Payment Recorded`)
    - Barge-in / interruption indicator (`Interrupted mid-reply` with `front_hand` icon showing live correction handling)
  - Bottom voice dock: active listening/speaking status, central `mic` toggle button, shortcut chips (`Confirmations` → `/voice/confirm`, `Clarify` → `/voice/clarify` when ambiguity exists).
- **Voice & Gemini Live Interaction:** **Core live audio/text turn loop.** Streams mic audio (PCM 16kHz) or text fallback over WebSocket to the Spring Boot Gemini Live proxy/orchestrator, receives streamed audio/text + structured tool-call proposals, supports barge-in cancellation.
- **Backend APIs:**
  - `WS /api/v1/voice/live` (real-time Gemini Live session proxy + intent/tool extraction + barge-in support)
  - `POST /api/v1/voice/interpret` (text/transcript fallback endpoint returning proposed action draft, clarification candidates, or approval requirement)

### 4. Product Clarification (`ProductClarificationPage`)
- **UI Elements:**
  - Header: back (→ `/voice`), `Clarify Product`, match count badge (`3 Matches`).
  - Context banner: `You said` + quoted transcript (`"2 Maggi packets"`) + helper copy.
  - Radio-style selectable product variant cards (`Maggi 2-Min Masala 70g`, `SKU-1055 • 36 pkts in stock • ₹14 per pkt`, etc.).
  - Footer CTAs: `Add {qty}x {selectedProduct} (₹{lineTotal})` (→ `/voice/confirm`) and `Speak Again` (→ `/voice`).
- **Voice & Confirmation:** Triggered when backend SKU resolution finds multiple fuzzy/ambiguous product matches. Shopkeeper can tap a variant or speak again to narrow down.
- **Backend APIs:**
  - `GET /api/v1/products/search?q=...`
  - `POST /api/v1/voice/drafts/{draftId}/select-product` (binds chosen `productId` and recomputes draft line total + stock/credit checks)

### 5. Transaction Confirmation (`TransactionConfirmationPage`)
- **UI Elements:**
  - Header: back (→ `/voice`), `Confirm Transaction`, quick `mic` button.
  - Original voice transcript banner (`You said (Hinglish)`).
  - Structured summary `card-elevated`: Action Type (`Udhaar Payment Received` / `Quick Sale` / `Credit Sale` / `PO Draft`), `Ready` or `Approval Required` status badge, key-value breakdown (`Amount Received`, `Customer`, `Previous Balance`, `New Balance`, `Payment Mode` — or bill line items for sales).
  - Feedback banner (success confirmation or rule warning/approval notice).
  - Footer CTAs: `Confirm ₹{amount} Payment` / `Confirm Bill` (executes backend commit) and `Cancel` (discards draft and returns to `/voice` or `/`).
- **Voice & Confirmation:** **Mandatory human-in-the-loop gate.** AI drafts never mutate inventory, sales, or udhaar directly without explicit user confirmation here (or owner approval in Approval Center if a policy threshold is exceeded).
- **Backend APIs:**
  - `GET /api/v1/voice/drafts/{draftId}`
  - `POST /api/v1/voice/drafts/{draftId}/confirm` (server-side validation, transactional DB write, or escalates to Approval Center if threshold breached)
  - `POST /api/v1/voice/drafts/{draftId}/cancel`

### 6. Inventory (`InventoryPage`)
- **UI Elements:**
  - Shared top bar + bottom nav (`Stock` active).
  - Title `Stock & Inventory` + `Reorder` pill button (→ `/purchase-orders`).
  - `input-field-icon` search bar (`Search products or SKU`).
  - `tabs-horizontal` filter (`All Items (N)` / `Low Stock (M)`).
  - Product list cards: product name, `Low Stock` warning badge when `stockQty <= reorderLevel`, `SKU-xxxx • N units left`, unit price `₹... per unit`.
- **Backend APIs:**
  - `GET /api/v1/products?search=&lowStockOnly=`
  - `POST /api/v1/products` / `PATCH /api/v1/products/{id}` (stock adjustments / item maintenance)

### 7. Sales (`SalesPage`)
- **UI Elements:**
  - Shared top bar + bottom nav (`Sales` active).
  - Title `Recent Sales` + `New Bill` mic button (→ `/voice?intent=sale`).
  - Today's Total summary card (`₹14,850`, bill count, split by `UPI` vs `Cash` / `Udhaar`).
  - `Transaction History` list of bill cards: Bill `#1084 • Customer`, timestamp + channel (`Recorded via Voice` / `Quick Bill`), total `₹`, itemized summary, payment mode badge (`UPI Paid`, `Added to Udhaar`, `Cash Paid`).
- **Backend APIs:**
  - `GET /api/v1/sales?date=today`
  - `GET /api/v1/sales/{id}`
  - `POST /api/v1/sales` (also invoked internally by confirmed voice draft commit)

### 8. Udhaar Ledger (`UdhaarLedgerPage`)
- **UI Elements:**
  - Shared top bar + bottom nav (`Udhaar` active).
  - Title `Udhaar Ledger` + `Record Payment` mic button (→ `/voice?intent=udhaar_payment`).
  - `Total Pending Udhaar` summary card (`₹18,450`, `₹... collected today`).
  - Customer khata cards:
    - Customer / shop name, contact phone, remaining balance (`₹700 Remaining`), `Near Limit` badge when close to credit limit.
    - Breakdown when relevant (`Previous`, `Paid Today`, `Remaining`).
    - Action buttons: `Record Payment` (opens confirmation/payment flow), `Remind` (generates WhatsApp/SMS reminder payload), or `Review Limit Override` (→ `/approvals`).
- **Backend APIs:**
  - `GET /api/v1/udhaar/customers`
  - `GET /api/v1/udhaar/customers/{id}/ledger`
  - `POST /api/v1/udhaar/customers/{id}/payments`
  - `POST /api/v1/udhaar/customers/{id}/remind`

### 9. Purchase Orders (`PurchaseOrdersPage`)
- **UI Elements:**
  - Header: back (→ `/`), `Purchase Orders`, quick `mic` button (→ `/voice?intent=purchase_order`).
  - `tabs-with-icon` (`Drafts (N)` with `edit_note`, `Ordered (M)` with `local_shipping`).
  - PO cards: PO code (`PO-204`), supplier name (`Mahavir Wholesalers`), status badge (`Needs Approval`, `Draft`, `In Transit`), line-item summary, `Estimated Total` / `Order Total`, and CTA (`Review & Approve` → `/approvals`, `Place Order` → submits draft within policy limit).
- **Backend APIs:**
  - `GET /api/v1/purchase-orders?status=`
  - `POST /api/v1/purchase-orders` (draft creation / auto-draft from low stock)
  - `POST /api/v1/purchase-orders/{id}/place` (validates threshold; commits order if `<= ₹10,000` or routes to Approval Center if `> ₹10,000`)

### 10. Approval Center (`ApprovalCenterPage`)
- **UI Elements:**
  - Header: back (→ `/`), `Approval Center`, amber `badge-numeric` + `Pending` label (`2 Pending`).
  - Explanatory helper card: *"High-value orders and credit-limit overrides require owner approval before VyaparVoice executes them."*
  - Approval cards (`card-action`):
    - **High-Value Purchase Order** (`PO-204 • Mahavir Wholesalers`, `Order Amount (Limit ₹10,000)`, original voice request quote, `Approve Order` / `Reject`).
    - **Udhaar Credit-Limit Override** (`Verma Dairy & Sweets`, `Current Udhaar / limit`, `New Bill Requested`, `Approve Override` / `Reject`).
- **Confirmation / Authority:** **Strict backend-enforced approval gate.** Approving or rejecting executes inside a database transaction, updates the underlying PO or pending sale/udhaar ledger, and writes an audit record.
- **Backend APIs:**
  - `GET /api/v1/approvals?status=PENDING`
  - `POST /api/v1/approvals/{id}/approve`
  - `POST /api/v1/approvals/{id}/reject`

### 11. Activity & Analytics (`ActivityAnalyticsPage`)
- **UI Elements:**
  - Header: back (→ `/`), title **`Activity & AI Cost`**.
  - 2×2 AI Telemetry KPI grid:
    - `Today's AI Actions` (total, succeeded vs failed)
    - `Average / Sample Latency` (`~310ms`, clearly labeled from actual logged requests)
    - `Success Rate` (`%` over last 24h)
    - `Estimated AI Cost` (`₹` total & average `₹/action` computed from actual Gemini usage metadata / token rates)
  - `Unit Economics (Monthly)` card: Subscription Price, Monthly AI Cost, Infrastructure Cost, Estimated Gross Margin (`%` + `₹ / store`).
  - `Recent AI Actions` log list: action type + entity, timestamp + language/channel, `Success`/`Failed` badge, transcript or error summary, `mono-sm` `Latency` and `Cost` per action.
- **Backend APIs:**
  - `GET /api/v1/activity/summary` (real aggregated metrics from `ai_action_logs` + configurable unit-economics constants)
  - `GET /api/v1/activity/logs?limit=20`

---

## 3. Reusable Frontend Components

| Component | File Path (`frontend/src/components/...`) | Role & Layout |
| :--- | :--- | :--- |
| `AppShell` | `layout/AppShell.tsx` | Shared `max-w-md` canvas, sticky store header, optional 5-slot bottom nav |
| `FlowHeader` | `layout/FlowHeader.tsx` | Back button + page title + optional right badge/mic action |
| `BottomNav` | `layout/BottomNav.tsx` | 5-column fixed bar with raised center `mic` button |
| `StatusBadge` | `ui/StatusBadge.tsx` | `badge-numeric`, `badge-success`, `badge-warning`, `badge-error`, `badge-dot` |
| `Button` | `ui/Button.tsx` | `button-primary`, `button-secondary`, `button-icon`, `button-with-icon`, `button-hero-inverted` |
| `Card` | `ui/Card.tsx` | `card-elevated`, `card-action`, `card-interactive` |
| `InputField` | `ui/InputField.tsx` | `input-field-text`, `input-field-icon` |
| `SegmentedTabs` | `ui/SegmentedTabs.tsx` | `tabs-horizontal`, `tabs-with-icon` |
| `CurrencyText` | `ui/CurrencyText.tsx` | `₹` Indian formatting (`en-IN`) + `tabular-nums` |
| `VoiceWaveformDock` | `voice/VoiceWaveformDock.tsx` | Listening/Thinking/Speaking/Interrupted state pills + mic toggle |
