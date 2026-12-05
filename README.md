# VyaparVoice AI

Voice-first business assistant for Indian kirana stores, built with **React + TypeScript + Vite + Tailwind CSS**, **Java 21 + Spring Boot 3 + PostgreSQL + Flyway**, and **Google Gemini Live API**.

> **Current Stage:** Phase 4 (Gemini Live Voice Pipeline, Tool Grounding, Clarification Sync, Confirmation Flows, and AI Telemetry).

---

## Prerequisites

- **Java 21** (`/opt/homebrew/opt/openjdk@21`)
- **Apache Maven 3.9+**
- **Podman** (with a running Podman machine and `/usr/local/bin/docker-compose` as Compose provider)
- **Node.js 20+ & npm**
- **Google Gemini API Key** (backend-only, required only for live Gemini voice sessions; automated unit/integration tests run offline with mocks)

---

## Quick Start

### 1. Configure Environment Variables

Root backend/database environment:

```bash
cp .env.example .env
```

Set your Gemini Live credentials in `.env` (never commit `.env` or expose `GEMINI_API_KEY` to `frontend/`):

```env
GEMINI_API_KEY=your_gemini_api_key_here
GEMINI_LIVE_MODEL=gemini-3.1-flash-live-preview
GEMINI_LIVE_VOICE=Puck
GEMINI_THINKING_LEVEL=minimal
GEMINI_VAD_SILENCE_MS=800
GEMINI_CONNECT_TIMEOUT_MS=10000
GEMINI_SESSION_TIMEOUT_MS=120000
GEMINI_INPUT_SAMPLE_RATE_HZ=16000
GEMINI_OUTPUT_SAMPLE_RATE_HZ=24000

# Official Modality Pricing for gemini-3.1-flash-live-preview (USD per 1M tokens)
# Cost figures are estimates only and USD_TO_INR_RATE is a configurable assumption.
GEMINI_TEXT_INPUT_USD_PER_1M_TOKENS=0.75
GEMINI_AUDIO_INPUT_USD_PER_1M_TOKENS=3.00
GEMINI_TEXT_OUTPUT_USD_PER_1M_TOKENS=4.50
GEMINI_AUDIO_OUTPUT_USD_PER_1M_TOKENS=12.00
USD_TO_INR_RATE=85.00
```

Default backend CORS origin (REST + WebSocket):

```env
# Comma-separated list for multiple allowed frontend origins:
# CORS_ALLOWED_ORIGINS=http://localhost:5173,https://app.example.com
CORS_ALLOWED_ORIGINS=http://localhost:5173
```

Frontend environment (`frontend/.env.example`):

```bash
cp frontend/.env.example frontend/.env
```

Default frontend API base URL (HTTPS automatically derives `wss://` for WebSocket; production builds require an explicit `VITE_API_BASE_URL` and never expose secrets with `VITE_` prefix):

```env
VITE_API_BASE_URL=http://localhost:8080
```

Both `.env` files are excluded from Git via `.gitignore`.

### 2. Start PostgreSQL 16 via Podman

```bash
podman compose up -d
podman exec vyaparvoice-postgres pg_isready -U vyaparvoice -d vyaparvoice
```

Stop PostgreSQL (preserving persistent volume `vyaparvoice_pgdata`):

```bash
podman compose down
```

### 3. Run & Test the Backend (Java 21)

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
cd backend
mvn test
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

- **Health:** `http://localhost:8080/actuator/health`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI JSON:** `http://localhost:8080/v3/api-docs`
- **Voice Status REST:** `GET http://localhost:8080/api/v1/voice/status`
- **Voice Live WebSocket Gateway:** `ws://localhost:8080/api/v1/voice/live?language=hinglish`
- **AI Cost & Latency Telemetry:** `GET http://localhost:8080/api/v1/activity/ai-telemetry`

### 4. Run & Test the Frontend (React + Vite)

```bash
cd frontend
npm install
npm test
npm run build
npm run dev
```

Open `http://localhost:5173` in your browser.

---

## Voice Architecture & Safety Boundaries

- **Browser → Backend Gateway → Gemini Live:** The browser captures 16-bit PCM mono 16 kHz microphone audio via Web Audio API and connects only to the Spring Boot WebSocket endpoint (`/api/v1/voice/live`). Spring Boot authenticates upstream with `GEMINI_API_KEY`.
- **Read-Only + Staging Tools Only:** Gemini receives read-only lookup tools (`get_store_config`, `search_products`, `list_customers`, `get_customer_ledger`, `list_suppliers`, `list_recent_activity`) plus non-committing draft staging tools (`prepare_transaction_draft`, `cancel_transaction_draft`).
- **Explicit UI Confirmation Required:** No sale, Udhaar credit/payment, stock adjustment, or purchase order is persisted during voice streaming. Staged drafts open `/voice/confirm` where explicit shopkeeper confirmation calls existing Phase 2 REST endpoints with a stable `Idempotency-Key`.

---

## Manual Live Gemini Test Procedure

Once `GEMINI_API_KEY` is set in `.env`, PostgreSQL is healthy, and both backend (`:8080`) and frontend (`:5173`) are running:

1. Navigate to `http://localhost:5173/voice`, confirm `Ready • Gemini Live` appears, click **Start Live Voice**, and allow browser microphone access.
2. **Scenario A (Ambiguous Sale & Clarification):** Say *"Bhai, do Maggi aur ek Amul milk add kar do."* Verify Gemini detects multiple Maggi variants, displays Clarification cards without auto-selecting, lets you select the exact variant on `/voice/clarify` (or inline), routes to `/voice/confirm`, and persists only after clicking **Confirm Sale**.
3. **Scenario B (Udhaar Payment):** Say *"Sharma ji ne 500 rupaye diye hain, udhaar mein adjust kar do."* Verify customer lookup, readback (`₹500`), explicit confirmation on `/voice/confirm`, and updated ledger balance.
4. **Scenario C (Credit Limit Override):** Request an Udhaar credit that exceeds the customer's limit and confirm on `/voice/confirm`; verify `PENDING_APPROVAL` escalation to `/approvals`.
5. **Scenario D (Inventory Stock Update):** Say *"5 Dairy Milk add kar do stock mein."* Verify stock delta preview on `/voice/confirm` and inventory update on click.
6. **Scenario E (PO Threshold Escalation):** Dictate a Purchase Order exceeding `₹10,000`; verify readback + `PENDING_APPROVAL` routing after confirmation.
7. **Scenario F (Barge-In / Interrupt):** Start speaking (or tap **Interrupt**) while Gemini is playing audio; verify playback stops immediately and the session cleanly resumes listening.
8. **Scenario G (Audit & AI Cost):** Open `/activity` (`Activity & AI Cost`) and verify persisted `ai_action_logs`, measured latency, token usage (or `Unavailable` if Gemini omits usage), and estimated INR cost.

---

## Demo Store Seed (`V2__domain_schema_and_seed.sql`)

Flyway seeds a default demo store automatically for local development:
- **Store ID:** `11111111-1111-1111-1111-111111111111`
- **Store Name:** `Gupta Kirana` (`Rajesh Gupta`, preferred language `hinglish`)
- **PO Approval Threshold:** `₹10,000.00`
- **Default Credit Limit:** `₹3,500.00`

---

## Documentation

- [Design System](docs/DESIGN.md)
- [Screen Mapping](docs/SCREEN_MAPPING.md)
- [Implementation Plan](docs/IMPLEMENTATION_PLAN.md)
