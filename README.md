# VyaparVoice AI

Voice-first business assistant for Indian kirana stores, built with **React 19 + TypeScript + Vite + Tailwind CSS**, **Java 21 + Spring Boot 3.5.7 + PostgreSQL 16 + Flyway**, and **Google Gemini Live API** (`gemini-3.1-flash-live-preview`).

---
## 🚀 Live Demo

🌐 **[Launch VyaparVoice AI](https://vyaparvoiceai.netlify.app)**

> Open the deployed application to explore the voice-first AI business assistant for kirana stores.
---

## Core Capabilities

- **Store Authentication & Tenant Isolation:** Email/password store registration & login (`BCrypt`), store-scoped `HS256` JWT Bearer auth + `X-Store-Id` verification, tab-scoped session restoration (`/api/v1/auth/me`), login rate limiting, environment-driven CORS (`app.cors`), and single-use 30-second WebSocket tickets (`/api/v1/auth/ws-ticket`).
- **Gemini Live Voice Assistant (`/voice`):** Real-time bidirectional `16 kHz` PCM audio streaming + Hinglish/Hindi/English text input over `/api/v1/voice/live`, adaptive `800ms` silence gating with explicit `audioStreamEnd` signalling, barge-in interruption handling, caption output sourced cleanly from `outputTranscription`, product variant disambiguation (`/voice/clarify`), and mandatory human confirmation (`/voice/confirm`) prior to database persistence.
- **Inventory & Catalog (`/inventory`):** Add, edit (`PUT /api/v1/products/{id}`), search (name, SKU, and Hinglish aliases), filter across **All Items**, **Low Stock**, and **Out of Stock** (`/api/v1/products/out-of-stock`), and apply controlled stock adjustments (`POST /api/v1/products/{id}/stock-adjustments`).
- **Sales & Reversals (`/sales`):** Record Cash, UPI, or Udhaar bills with server-computed totals and idempotency keys, view today's collection summary, and perform audited sale cancellation/reversals (`POST /api/v1/sales/{id}/cancel`).
- **Udhaar Khata Ledger (`/udhaar`):** Create and edit customer accounts (`POST /api/v1/customers`, `PUT /api/v1/customers/{id}`), check reconciled outstanding balances, record idempotent credits and payments (`CASH`, `UPI`, `BANK_TRANSFER`), and trigger credit-limit override approvals.
- **Suppliers & Purchase Orders (`/purchase-orders`):** Add suppliers (`POST /api/v1/suppliers`), create/edit/submit/cancel purchase order drafts, and automatically route orders exceeding the store PO threshold (`₹10,000` default) to the Approval Center.
- **Approval Center & AI Analytics (`/approvals`, `/activity`):** Owner-enforced approval/rejection for high-value POs and credit-limit overrides, store activity audit trail, and Gemini Live token/modality cost and per-turn latency analytics (`/api/v1/activity/ai-telemetry`).

---

## Prerequisites

- **Java 21** (`/opt/homebrew/opt/openjdk@21` recommended)
- **Apache Maven 3.9+**
- **Podman** (with a running Podman machine and `/usr/local/bin/docker-compose` or `podman compose`)
- **Node.js 20+ & npm**
- **Google Gemini API Key** (backend-only; required only for live Gemini voice sessions—automated unit and integration tests run offline with mocks)

---

## Running the App Locally

### 1. Configure Environment Variables

Create the root `.env` from `.env.example`:

```bash
cp .env.example .env
```

Update `.env` with local PostgreSQL credentials, a strong 32+ character `JWT_SECRET`, and (for live voice) your `GEMINI_API_KEY`:

```env
# PostgreSQL Container & Spring Datasource
POSTGRES_DB=vyaparvoice
POSTGRES_USER=vyaparvoice
POSTGRES_PASSWORD=change_me_local_dev_password
POSTGRES_HOST=localhost
POSTGRES_PORT=5432

# Backend Server & Profile
SERVER_PORT=8080
SPRING_PROFILES_ACTIVE=dev

# CORS (REST + WebSocket share allowed origins)
CORS_ALLOWED_ORIGINS=http://localhost:5173

# Store JWT Security (generate with: openssl rand -base64 32)
JWT_SECRET=replace_with_a_strong_random_secret_at_least_32_characters

# Optional demo credential seeding for seeded Gupta Kirana store
DEMO_STORE_EMAIL=demo@guptakirana.in
DEMO_STORE_PASSWORD=demo1234

# Google Gemini Live API (Backend-Only — never expose to frontend)
GEMINI_API_KEY=your_gemini_api_key_here
GEMINI_LIVE_MODEL=gemini-3.1-flash-live-preview
GEMINI_LIVE_VOICE=Puck
GEMINI_THINKING_LEVEL=minimal
GEMINI_VAD_SILENCE_MS=800
```

Create `frontend/.env` from `frontend/.env.example`:

```bash
cp frontend/.env.example frontend/.env
```

Default `frontend/.env` points to the local Spring Boot backend (HTTP derives `ws://` and HTTPS derives `wss://` for the WebSocket connection; production builds require `VITE_API_BASE_URL` and fail if omitted):

```env
VITE_API_BASE_URL=http://localhost:8080
```

Both `.env` files are ignored by Git via `.gitignore`. Never commit secrets or place keys inside `VITE_*` variables.

### 2. Start PostgreSQL 16 (Podman)

```bash
podman compose up -d
podman exec vyaparvoice-postgres pg_isready -U vyaparvoice -d vyaparvoice
```

Stop PostgreSQL later (preserving the `vyaparvoice_pgdata` volume):

```bash
podman compose down
```

### 3. Start & Test the Backend (Java 21 / Spring Boot 3.5.7)

Spring Boot imports root `.env` automatically and runs Flyway migrations (`V1__init.sql` through `V7__store_auth_and_ws_tickets.sql`) on startup.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
cd backend
mvn test
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

> **Test Database Isolation:** Integration tests automatically connect to or create an isolated PostgreSQL database ending in `_test` (default `vyaparvoice_test` via `TestDatabaseInitializer`) and refuse to clean non-test databases, leaving `vyaparvoice` development data untouched.

Useful backend endpoints once running (`:8080`):
- **Health:** `GET http://localhost:8080/actuator/health`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI JSON:** `http://localhost:8080/v3/api-docs`
- **Voice Status:** `GET http://localhost:8080/api/v1/voice/status`
- **Voice Live WebSocket:** `ws://localhost:8080/api/v1/voice/live?ticket=<wsTicket>`
- **AI Cost & Latency Telemetry:** `GET http://localhost:8080/api/v1/activity/ai-telemetry`

### 4. Start & Test the Frontend (React 19 + TypeScript + Vite)

In a second terminal:

```bash
cd frontend
npm install
npm test
npm run build
npm run dev
```

Open `http://localhost:5173` in your browser. Use **Register** (`/register`) to create a new store account, or sign in at `/login` (if `DEMO_STORE_PASSWORD` is configured in `.env`, you can log in as `demo@guptakirana.in`).

---

## Voice Architecture & Safety Boundaries

- **Browser → Authenticated Ticket → Backend Gateway → Gemini Live:** The browser captures 16-bit mono PCM microphone audio at `16 kHz`, requests a single-use `30s` ticket from `POST /api/v1/auth/ws-ticket`, and opens `WS /api/v1/voice/live?ticket=...` to Spring Boot. Spring Boot connects upstream to Google Gemini Live using the server-side `GEMINI_API_KEY`.
- **Serialized WebSocket Writes & Turn Completion:** `DefaultGeminiLiveClient` serializes outbound WebSocket frames per session and transmits explicit `realtimeInput.audioStreamEnd: true` when client `speech_ended` arrives. Spoken captions read strictly from `serverContent.outputTranscription` in `AUDIO` response mode.
- **Strictly Controlled Tools (`VoiceToolExecutor`):** Gemini is restricted to read-only lookups (`search_products`, `get_product_stock`, `search_customers`, `get_customer_balance`, `get_customer_ledger`, `search_suppliers`) and non-committing draft staging (`prepare_transaction_draft`, `cancel_transaction_draft`).
- **Mandatory Human Confirmation & Owner Approvals:** Voice interactions never directly write sales, payments, stock adjustments, or purchase orders. Drafts route through `/voice/clarify` (when multiple catalog variants or customers match) and `/voice/confirm`, where explicit shopkeeper confirmation invokes transactional REST endpoints using a stable `Idempotency-Key`.

---

## Demo Store Seed (`V2__domain_schema_and_seed.sql`)

Flyway seeds a baseline store for local development and tests:
- **Store ID:** `11111111-1111-1111-1111-111111111111`
- **Store Name:** `Gupta Kirana` (`Rajesh Gupta`, preferred language `hinglish`)
- **PO Approval Threshold:** `₹10,000.00`
- **Default Credit Limit:** `₹3,500.00`
- **Catalog & Khata Seed:** 10 kirana products (including 3 Maggi variants and Hinglish aliases), 4 Udhaar customers, and 3 wholesalers (`Mahavir Wholesalers`, `Metro Cash & Carry`, `Hindustan Unilever Depot`).
- **Demo Credentials (Optional):** Set `DEMO_STORE_EMAIL` and `DEMO_STORE_PASSWORD` in `.env` so `DemoStoreCredentialInitializer` sets login credentials if the demo store does not yet have a password.

---

## Manual Live Gemini Test Checklist

With `GEMINI_API_KEY` set in `.env`, PostgreSQL running, backend on `:8080`, and frontend on `:5173`:

1. Sign in, open `http://localhost:5173/voice`, confirm `Ready` appears, click **Start Live Voice**, and grant microphone permission.
2. **Ambiguous Sale & Clarification:** Say *"Bhai, do Maggi aur ek Amul milk add kar do."* Verify clarification cards appear for Maggi variants, select a variant on `/voice/clarify`, review `/voice/confirm`, and confirm the sale.
3. **Udhaar Payment:** Say *"Sharma ji ne 500 rupaye diye hain, udhaar mein adjust kar do."* Verify balance readback (`₹500`), explicit confirmation on `/voice/confirm`, and updated ledger history.
4. **Credit-Limit Override:** Record credit pushing a customer past `creditLimitInr`; confirm `PENDING_APPROVAL` routing to `/approvals`.
5. **Stock Adjustment & Product Edit:** Say *"5 Dairy Milk add kar do stock mein"* and confirm; also verify manual editing (`Edit Product`) and filtering (`All Items`, `Low Stock`, `Out of Stock`) on `/inventory`.
6. **PO Threshold Escalation:** Dictate or draft a Purchase Order exceeding `₹10,000`; verify `PENDING_APPROVAL` routing to `/approvals`.
7. **Barge-In / Interrupt:** Speak or tap **Interrupt** mid-playback; confirm audio stops immediately and state returns cleanly to `Listening`.
8. **AI Cost & Latency Telemetry:** Open `/activity` to inspect `ai_action_logs`, per-turn latency metrics, token usage breakdown, and estimated INR cost.

---

## Documentation

- [Design System](docs/DESIGN.md)
- [Screen Mapping](docs/SCREEN_MAPPING.md)

## Simple Architecture Diagram
![architecture_diagram.png](docs/architecture_diagram.png)

## Screenshots

### Login
![Login.png](screenshots/Login.png)

### Register
![Register.png](screenshots/Register.png)

### HomePage
![HomePage.png](screenshots/HomePage.png)

### Sales
![Sales.png](screenshots/Sales.png)

### Inventory
![Inventory.png](screenshots/Inventory.png)

### Udhaar
![Udhaar.png](screenshots/Udhaar.png)

### Purchase Orders
![PurchaseOrder.png](screenshots/PurchaseOrder.png)

### Approvals
![Approval.png](screenshots/Approval.png)

### AI Activity
![AI_Activity.png](screenshots/AI_Activity.png)

### Voice Assistant
![VoiceAssistant.png](screenshots/VoiceAssistant.png)
