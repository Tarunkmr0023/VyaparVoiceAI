-- VyaparVoice AI Phase 1 Core Multi-Store Schema
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE stores (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(120) NOT NULL,
    owner_name VARCHAR(120) NOT NULL,
    preferred_language VARCHAR(20) NOT NULL DEFAULT 'hinglish',
    po_approval_limit_inr NUMERIC(12, 2) NOT NULL DEFAULT 10000.00,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE products (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    sku VARCHAR(40) NOT NULL,
    name VARCHAR(160) NOT NULL,
    category VARCHAR(80),
    unit_label VARCHAR(32) NOT NULL,
    unit_price_inr NUMERIC(12, 2) NOT NULL,
    stock_qty INTEGER NOT NULL DEFAULT 0,
    reorder_level INTEGER NOT NULL DEFAULT 5,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_products_store_sku UNIQUE (store_id, sku),
    CONSTRAINT chk_products_price_non_negative CHECK (unit_price_inr >= 0),
    CONSTRAINT chk_products_stock_non_negative CHECK (stock_qty >= 0)
);

CREATE INDEX idx_products_store_id ON products(store_id);
CREATE INDEX idx_products_store_name ON products(store_id, name);

CREATE TABLE customers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    shop_name VARCHAR(160),
    phone VARCHAR(20),
    credit_limit_inr NUMERIC(12, 2) NOT NULL DEFAULT 3500.00,
    current_balance_inr NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    last_paid_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_customers_credit_limit CHECK (credit_limit_inr >= 0),
    CONSTRAINT chk_customers_balance CHECK (current_balance_inr >= 0)
);

CREATE INDEX idx_customers_store_id ON customers(store_id);
CREATE INDEX idx_customers_store_name ON customers(store_id, name);

CREATE TABLE sales (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    bill_number VARCHAR(40) NOT NULL,
    customer_id UUID REFERENCES customers(id) ON DELETE SET NULL,
    customer_label VARCHAR(160) NOT NULL,
    payment_mode VARCHAR(20) NOT NULL,
    channel VARCHAR(20) NOT NULL,
    total_amount_inr NUMERIC(12, 2) NOT NULL,
    status VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_sales_store_bill UNIQUE (store_id, bill_number),
    CONSTRAINT chk_sales_total CHECK (total_amount_inr >= 0)
);

CREATE INDEX idx_sales_store_created ON sales(store_id, created_at DESC);

CREATE TABLE sale_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    sale_id UUID NOT NULL REFERENCES sales(id) ON DELETE CASCADE,
    product_id UUID NOT NULL REFERENCES products(id),
    product_name_snapshot VARCHAR(160) NOT NULL,
    quantity INTEGER NOT NULL,
    unit_price_inr NUMERIC(12, 2) NOT NULL,
    line_total_inr NUMERIC(12, 2) NOT NULL,
    CONSTRAINT chk_sale_items_qty CHECK (quantity > 0)
);

CREATE INDEX idx_sale_items_store_id ON sale_items(store_id);
CREATE INDEX idx_sale_items_sale_id ON sale_items(sale_id);

CREATE TABLE udhaar_ledger_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    customer_id UUID NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
    entry_type VARCHAR(30) NOT NULL,
    amount_inr NUMERIC(12, 2) NOT NULL,
    balance_after_inr NUMERIC(12, 2) NOT NULL,
    payment_mode VARCHAR(20),
    sale_id UUID REFERENCES sales(id) ON DELETE SET NULL,
    note VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_udhaar_store_customer ON udhaar_ledger_entries(store_id, customer_id, created_at DESC);

CREATE TABLE purchase_orders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    po_number VARCHAR(40) NOT NULL,
    supplier_name VARCHAR(160) NOT NULL,
    status VARCHAR(30) NOT NULL,
    estimated_total_inr NUMERIC(12, 2) NOT NULL,
    source_transcript TEXT,
    expected_delivery_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_po_store_number UNIQUE (store_id, po_number),
    CONSTRAINT chk_po_total CHECK (estimated_total_inr >= 0)
);

CREATE INDEX idx_po_store_status ON purchase_orders(store_id, status);

CREATE TABLE purchase_order_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    purchase_order_id UUID NOT NULL REFERENCES purchase_orders(id) ON DELETE CASCADE,
    product_id UUID REFERENCES products(id) ON DELETE SET NULL,
    product_name_snapshot VARCHAR(160) NOT NULL,
    quantity INTEGER NOT NULL,
    estimated_unit_cost_inr NUMERIC(12, 2) NOT NULL,
    CONSTRAINT chk_po_items_qty CHECK (quantity > 0)
);

CREATE INDEX idx_po_items_store_id ON purchase_order_items(store_id);
CREATE INDEX idx_po_items_po_id ON purchase_order_items(purchase_order_id);

CREATE TABLE approval_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    request_type VARCHAR(40) NOT NULL,
    reference_id UUID NOT NULL,
    title VARCHAR(160) NOT NULL,
    subtitle VARCHAR(200),
    amount_inr NUMERIC(12, 2) NOT NULL,
    limit_inr NUMERIC(12, 2) NOT NULL,
    voice_transcript TEXT,
    status VARCHAR(20) NOT NULL,
    decided_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_approvals_store_status ON approval_requests(store_id, status, created_at DESC);

CREATE TABLE voice_drafts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    action_type VARCHAR(40) NOT NULL,
    language VARCHAR(20) NOT NULL,
    raw_transcript TEXT NOT NULL,
    structured_payload_json JSONB NOT NULL,
    clarification_options_json JSONB,
    status VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ
);

CREATE INDEX idx_voice_drafts_store_status ON voice_drafts(store_id, status, created_at DESC);

CREATE TABLE ai_action_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    action_type VARCHAR(40) NOT NULL,
    summary_title VARCHAR(160) NOT NULL,
    language VARCHAR(20) NOT NULL,
    transcript TEXT,
    status VARCHAR(20) NOT NULL,
    error_message VARCHAR(500),
    latency_ms INTEGER,
    input_tokens INTEGER,
    output_tokens INTEGER,
    estimated_cost_inr NUMERIC(10, 4),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ai_logs_store_created ON ai_action_logs(store_id, created_at DESC);
