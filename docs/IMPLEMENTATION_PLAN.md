# VyaparVoice AI — Implementation Plan

---

## 1. Environment Verification Summary

Verified on the target macOS host (`arm64`):

| Tool | Requirement | Detected Version / Status | Notes |
| :--- | :--- | :--- | :--- |
| **Java** | Java 21 | **OpenJDK `21.0.12`** (`/opt/homebrew/opt/openjdk@21/bin/java`) | Ready. Note: `openjdk@26` (`26.0.2`) is also installed and currently picked up by `mvn` when `JAVA_HOME` is unset; set `JAVA_HOME=/opt/homebrew/opt/openjdk@21` when building/running backend. |
| **Maven** | Maven 3.9+ | **Apache Maven `3.9.16`** | Ready. |
| **Node.js** | Node 18+/20+ | **Node `v26.7.0`** | Ready. |
| **npm** | npm 9+ | **npm `11.19.0`** | Ready. |
| **Docker / Compose** | Docker + Compose | **`docker` CLI not installed**; **Podman `6.1.4`** (`/opt/podman/bin/podman` + `Podman Desktop.app`) & **Docker Compose `v5.7.1`** (`/usr/local/bin/docker-compose`) installed | Local PostgreSQL can run via `podman compose` / `docker-compose` with Podman machine + socket enabled (or `docker` CLI symlink/Docker Desktop if preferred). |

---

## 2. Project Structure

```text
VyaparVoiceAI/
├── docker-compose.yml              # Local PostgreSQL 16 service (+ optional Adminer/healthcheck)
├── .env.example                    # DB credentials, GEMINI_API_KEY, approval thresholds
├── docs/
│   ├── DESIGN.md                   # Preserved VyaparVoice AI Design System spec
│   ├── SCREEN_MAPPING.md           # 11-screen to React/API mapping
│   └── IMPLEMENTATION_PLAN.md      # This plan
├── backend/                        # Java 21 + Spring Boot 3.x + Maven
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/vyaparvoice/
│       │   ├── config/             # CORS, WebSocket, Gemini config, Jackson, OpenAPI
│       │   ├── store/              # Store profile & sample data seeding
│       │   ├── product/            # Inventory & SKU search/disambiguation
│       │   ├── sales/              # Bills, bill items, payment modes
│       │   ├── udhaar/             # Credit customers, khata ledger entries, reminders
│       │   ├── purchaseorder/      # Suppliers, PO drafts, order placement
│       │   ├── approval/           # Approval rules & owner approve/reject workflow
│       │   ├── voice/              # Drafts, intent resolution, Gemini Live WS & REST
│       │   ├── activity/           # AI action logs, latency/cost telemetry, unit economics
│       │   └── common/             # Exceptions, ApiError, Currency/Validation helpers
│       ├── main/resources/
│       │   ├── application.yml
│       │   └── db/migration/       # Flyway V1__init.sql, V2__seed_sample_store.sql
│       └── test/java/com/vyaparvoice/
└── frontend/                       # React + TypeScript + Vite + Tailwind CSS
    ├── package.json
    ├── tailwind.config.ts          # Design system tokens from docs/DESIGN.md
    ├── index.html                  # Mulish, Instrument Sans, Spline Sans Mono, Material Symbols
    └── src/
        ├── api/                    # Typed REST & WebSocket clients
        ├── types/                  # Shared TS domain DTOs
        ├── components/             # Design-system UI, layout, and voice components
        ├── pages/                  # 11 application page modules
        └── test/                   # Vitest + React Testing Library tests
```

---

## 3. Architecture & Data Flow

### Core Principle: Backend Authority
The **Spring Boot backend** owns all business rules, validation, financial calculations, credit-limit checks, approval thresholds, and PostgreSQL transactions. The frontend and Gemini Live AI only propose structured drafts; **nothing is persisted until confirmed by the shopkeeper (or approved by the owner in Approval Center)** and validated on the server.

### Voice-to-Database Data Flow
1. **Capture (Frontend):** Shopkeeper taps `mic` (`VoiceAssistantPage`), streams 16kHz PCM audio over WebSocket (`/api/v1/voice/live`) or sends Hinglish/Hindi/English text via `/api/v1/voice/interpret`.
2. **Understand (Backend + Gemini Live):** Backend relays audio/context (store catalog summary, customer names, language preference) to **Google Gemini Live API** with declared function/tool schemas (`propose_sale`, `propose_udhaar_payment`, `propose_stock_lookup`, `propose_purchase_order`).
3. **Barge-In & State Sync:** If the shopkeeper interrupts mid-reply, frontend sends an interrupt signal and stops TTS/audio playback immediately; Gemini Live cancels the current turn and transitions state `Speaking` → `Interrupted` → `Listening`.
4. **Resolve & Guard (Backend):**
   - Product name fuzzy/SKU matching: if multiple matches exist (e.g. `"2 Maggi packets"` → 70g vs 140g vs Atta), backend saves a `VoiceDraft` with `status = NEEDS_CLARIFICATION` and returns candidates → UI opens `ProductClarificationPage`.
   - Policy checks:
     - PO total `> ₹10,000` → requires owner approval (`ApprovalRequest` of type `HIGH_VALUE_PO`).
     - Credit sale pushing customer balance `> creditLimit` → requires owner approval (`ApprovalRequest` of type `CREDIT_LIMIT_OVERRIDE`).
5. **Human Confirmation (`TransactionConfirmationPage`):** Shopkeeper reviews exact structured values (`₹`, customer, balance delta, items) and taps `Confirm`.
6. **Transactional Commit (`@Transactional`):** Backend validates stock availability, updates `products.stock_qty`, creates `sales` / `udhaar_ledger_entries` / `purchase_orders` / `approval_requests`, and records `ai_action_logs` (transcript, latency ms, token usage, estimated cost in `₹`, status).

---

## 4. Backend Modules (Java 21 + Spring Boot 3.x)

- **`store`**: Store profile (`Gupta Kirana`, owner name, preferred language, PO approval threshold `₹10,000`), sample dataset loader endpoint (idempotent seed for demo).
- **`product`**: Product CRUD, SKU lookup, fuzzy search for voice disambiguation, `stockQty <= reorderLevel` alerts, optimistic locking (`@Version`) on stock updates.
- **`sales`**: Sale creation, itemized line calculation on server (ignores client totals), payment modes (`CASH`, `UPI`, `UDHAAR`), daily summary aggregation.
- **`udhaar`**: Customer khata accounts, credit limits, payment recording, credit-sale ledger entries, WhatsApp reminder message generator.
- **`purchaseorder`**: PO drafts (manual, voice, or auto-drafted from low-stock items), supplier metadata, state machine (`DRAFT` → `PENDING_APPROVAL` / `ORDERED` → `RECEIVED`).
- **`approval`**: Centralized policy evaluator + `ApprovalRequest` queue; transactional `approve()` and `reject()` that execute or cancel the linked PO / credit-override sale.
- **`voice`**:
  - `GeminiLiveGateway`: WebSocket client to Gemini Multimodal Live API (`bidiGenerateContent`) + REST fallback for deterministic testing/text input.
  - `VoiceDraftService`: Manages `voice_drafts` lifecycle (`DRAFT`, `NEEDS_CLARIFICATION`, `READY`, `CONFIRMED`, `PENDING_APPROVAL`, `CANCELLED`).
- **`activity`**: `AiActionLog` recorder + summary calculator (success rate, real average latency, real token-based estimated cost in `₹`, configurable monthly unit economics).

---

## 5. Frontend Modules (React + TypeScript + Vite + Tailwind CSS)

- **Design Tokens (`tailwind.config.ts` & `index.css`):** Exact colors, `Mulish` / `Instrument Sans` / `Spline Sans Mono`, spacing, radii, and transitions from `docs/DESIGN.md`.
- **Shared Shell & UI (`src/components/`):** `AppShell`, `BottomNav`, `FlowHeader`, `Button`, `Card`, `StatusBadge`, `InputField`, `SegmentedTabs`, `CurrencyText`.
- **Pages (`src/pages/`):** Implementation of the 11 application screens listed in `docs/SCREEN_MAPPING.md`.
- **Voice Audio Pipeline (`src/voice/`):** `AudioWorklet` / `MediaRecorder` PCM capture, WebSocket client for `/api/v1/voice/live`, barge-in playback queue cancellation, and Hinglish text fallback input for noisy/headless testing.
- **State & Data Fetching:** Lightweight `@tanstack/react-query` (or typed `fetch` hooks) backed strictly by backend PostgreSQL APIs—never mocked as persisted data.

---

## 6. Database Entities & Flyway Migrations

Managed via Flyway (`src/main/resources/db/migration/`):

1. `stores` (`id`, `name`, `owner_name`, `preferred_language`, `po_approval_limit_inr`, `created_at`, `updated_at`)
2. `products` (`id`, `store_id`, `sku`, `name`, `category`, `unit_label`, `unit_price_inr`, `stock_qty`, `reorder_level`, `version`, `updated_at`)
3. `customers` (`id`, `store_id`, `name`, `shop_name`, `phone`, `credit_limit_inr`, `current_balance_inr`, `last_paid_at`, `version`)
4. `sales` (`id`, `store_id`, `bill_number`, `customer_id` nullable, `customer_label`, `payment_mode`, `channel` [`VOICE`/`QUICK_BILL`], `total_amount_inr`, `status` [`COMPLETED`/`PENDING_APPROVAL`/`REJECTED`], `created_at`)
5. `sale_items` (`id`, `sale_id`, `product_id`, `product_name_snapshot`, `quantity`, `unit_price_inr`, `line_total_inr`)
6. `udhaar_ledger_entries` (`id`, `store_id`, `customer_id`, `entry_type` [`CREDIT_SALE`/`PAYMENT_RECEIVED`/`ADJUSTMENT`], `amount_inr`, `balance_after_inr`, `payment_mode`, `sale_id` nullable, `note`, `created_at`)
7. `purchase_orders` (`id`, `store_id`, `po_number`, `supplier_name`, `status` [`DRAFT`/`PENDING_APPROVAL`/`ORDERED`/`IN_TRANSIT`/`RECEIVED`/`REJECTED`], `estimated_total_inr`, `source_transcript`, `expected_delivery_at`, `created_at`)
8. `purchase_order_items` (`id`, `purchase_order_id`, `product_id`, `quantity`, `estimated_unit_cost_inr`)
9. `approval_requests` (`id`, `store_id`, `request_type` [`HIGH_VALUE_PO`/`CREDIT_LIMIT_OVERRIDE`], `reference_id`, `title`, `subtitle`, `amount_inr`, `limit_inr`, `voice_transcript`, `status` [`PENDING`/`APPROVED`/`REJECTED`], `decided_at`, `created_at`)
10. `voice_drafts` (`id`, `store_id`, `action_type`, `language`, `raw_transcript`, `structured_payload_json`, `clarification_options_json`, `status`, `created_at`, `expires_at`)
11. `ai_action_logs` (`id`, `store_id`, `action_type`, `summary_title`, `language`, `transcript`, `status` [`SUCCESS`/`FAILED`], `error_message`, `latency_ms`, `input_tokens`, `output_tokens`, `estimated_cost_inr`, `created_at`)

---

## 7. API Endpoints Overview

- **Store:** `GET /api/v1/store`, `POST /api/v1/store/setup`, `POST /api/v1/store/seed-sample`
- **Dashboard:** `GET /api/v1/dashboard/summary`
- **Products / Inventory:** `GET /api/v1/products`, `POST /api/v1/products`, `PATCH /api/v1/products/{id}`
- **Sales:** `GET /api/v1/sales`, `GET /api/v1/sales/{id}`, `POST /api/v1/sales`
- **Udhaar:** `GET /api/v1/udhaar/customers`, `GET /api/v1/udhaar/customers/{id}/ledger`, `POST /api/v1/udhaar/customers/{id}/payments`, `POST /api/v1/udhaar/customers/{id}/remind`
- **Purchase Orders:** `GET /api/v1/purchase-orders`, `POST /api/v1/purchase-orders`, `POST /api/v1/purchase-orders/auto-draft-low-stock`, `POST /api/v1/purchase-orders/{id}/place`
- **Approvals:** `GET /api/v1/approvals`, `POST /api/v1/approvals/{id}/approve`, `POST /api/v1/approvals/{id}/reject`
- **Voice & Gemini Live:** `WS /api/v1/voice/live`, `POST /api/v1/voice/interpret`, `GET /api/v1/voice/drafts/{id}`, `POST /api/v1/voice/drafts/{id}/select-product`, `POST /api/v1/voice/drafts/{id}/confirm`, `POST /api/v1/voice/drafts/{id}/cancel`
- **Activity & AI Cost:** `GET /api/v1/activity/summary`, `GET /api/v1/activity/logs`

---

## 8. Gemini Live API Integration Approach

- **Server-Side API Key Security:** `GEMINI_API_KEY` lives strictly in backend environment variables (never exposed to the browser).
- **Audio & Turn Orchestration:**
  - Browser captures microphone PCM audio (`16kHz`, mono, 16-bit LE) and streams chunks over `WS /api/v1/voice/live` to Spring Boot.
  - Spring Boot maintains the upstream WebSocket session to Google Gemini Live API (`bidiGenerateContent`), configured with a kirana *munim* system prompt supporting Hindi, Hinglish, and English plus structured tool declarations.
  - **Barge-In:** Client energy/VAD or tap-to-interrupt sends `{ type: "interrupt" }`, stopping local audio playback and signaling Gemini Live to abort the active generation turn.
  - **Tool Execution Guard:** Gemini tool calls only create or update a `VoiceDraft` (never directly mutating sales/udhaar/PO tables). Only `POST /api/v1/voice/drafts/{id}/confirm` (or Approval Center) commits data.
  - **Telemetry:** Every voice turn logs actual elapsed `latency_ms` and Gemini `usageMetadata` tokens/cost into `ai_action_logs`.
  - **Graceful Fallback:** If `GEMINI_API_KEY` is absent in local dev or CI, `/api/v1/voice/interpret` still supports deterministic rule/test mode when explicitly configured, while clearly reporting AI provider status in `/activity`.

---

## 9. Testing Strategy

- **Backend Unit Tests (JUnit 5 + Mockito):**
  - Server-side bill totals, stock deduction checks, udhaar balance math, PO `> ₹10,000` approval trigger, credit-limit override trigger, AI cost calculation.
- **Backend Integration Tests (Spring Boot Test + PostgreSQL Testcontainers / Flyway):**
  - Full Flyway migrations, transactional rollback on insufficient stock, approval -> PO/sale commit lifecycle, REST controller contract tests (`MockMvc`).
- **Frontend Unit & Component Tests (Vitest + React Testing Library):**
  - Tokenized UI components, currency formatting (`₹`), Product Clarification selection, Transaction Confirmation flow, Approval Center actions, API error handling.
- **End-to-End Verification:**
  - Start PostgreSQL via Compose, run Spring Boot + Vite dev servers, verify core flows end-to-end against real persisted PostgreSQL data.

---

## 10. Proposed Development Phases

### Phase 1 — Infrastructure, Database & Backend Foundation
- Add `docker-compose.yml` (PostgreSQL 16) and `.env.example`.
- Initialize Spring Boot 3.x Maven project (Java 21) with Flyway, JPA, WebSocket, Validation, PostgreSQL driver.
- Author `V1__init.sql` (schema) and `V2__seed_sample_store.sql` (optional sample trigger data).
- Verify Flyway migrations and Spring Boot startup against PostgreSQL.

### Phase 2 — Core Domain Services & Business Rules
- Implement `store`, `product`, `sales`, `udhaar`, `purchaseorder`, `approval`, and `activity` services + REST controllers.
- Enforce server-side totals, stock validation, PO `₹10,000` approval gate, and credit-limit override gate.
- Add JUnit 5 + integration tests covering all business rules.

### Phase 3 — Frontend Design System & Core Navigation Screens
- Initialize React + TypeScript + Vite + Tailwind CSS project with design tokens (`tailwind.config.ts`, fonts, Material Symbols).
- Build reusable UI components (`AppShell`, `BottomNav`, `FlowHeader`, `Button`, `Card`, `StatusBadge`, `InputField`, `SegmentedTabs`).
- Implement and wire **Login / Store Setup**, **Home Dashboard**, **Inventory**, **Sales**, **Udhaar Ledger**, **Purchase Orders**, **Approval Center**, and **Activity & AI Cost** to live backend APIs.

### Phase 4 — Gemini Live Voice Pipeline & Confirmation Flows
- Implement Spring Boot `GeminiLiveGateway` (`WS /api/v1/voice/live`), `VoiceDraftService`, product ambiguity detection, and `ai_action_logs` telemetry.
- Implement **Voice Assistant** (live mic streaming, 4 states, barge-in), **Product Clarification**, and **Transaction Confirmation** pages.
- Add voice fallback & confirmation tests.

### Phase 5 — End-to-End Verification & Polish
- Verify all 11 screens visually against `docs/DESIGN.md` and `docs/SCREEN_MAPPING.md` on `390px` mobile and responsive tablet/desktop viewports.
- Run full backend (`mvn test`) and frontend (`npm test`, `npm run build`) suites and verify persisted state across reloads.
