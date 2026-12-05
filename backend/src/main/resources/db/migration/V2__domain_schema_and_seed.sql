-- VyaparVoice AI Phase 2: Suppliers, Product Aliases, Idempotency, Activity Audit Logs, and Demo Store Seed

ALTER TABLE stores
    ADD COLUMN IF NOT EXISTS default_credit_limit_inr NUMERIC(12, 2) NOT NULL DEFAULT 3500.00,
    ADD COLUMN IF NOT EXISTS po_confirmation_policy VARCHAR(40) NOT NULL DEFAULT 'CONFIRM_WITHIN_LIMIT';

CREATE TABLE product_aliases (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    alias VARCHAR(120) NOT NULL,
    CONSTRAINT uq_product_aliases_store_product_alias UNIQUE (store_id, product_id, alias)
);

CREATE INDEX idx_product_aliases_store_alias ON product_aliases(store_id, LOWER(alias));
CREATE INDEX idx_product_aliases_product_id ON product_aliases(product_id);

CREATE TABLE suppliers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name VARCHAR(160) NOT NULL,
    contact_name VARCHAR(120),
    phone VARCHAR(20),
    gstin VARCHAR(20),
    address VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_suppliers_store_name UNIQUE (store_id, name)
);

CREATE INDEX idx_suppliers_store_id ON suppliers(store_id);

ALTER TABLE sales
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(100),
    ADD COLUMN IF NOT EXISTS idempotency_hash VARCHAR(64);

CREATE UNIQUE INDEX uq_sales_store_idempotency
    ON sales(store_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

ALTER TABLE udhaar_ledger_entries
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(100),
    ADD COLUMN IF NOT EXISTS idempotency_hash VARCHAR(64);

CREATE UNIQUE INDEX uq_udhaar_store_idempotency
    ON udhaar_ledger_entries(store_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

ALTER TABLE purchase_orders
    ADD COLUMN IF NOT EXISTS supplier_id UUID REFERENCES suppliers(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS approved_by VARCHAR(120),
    ADD COLUMN IF NOT EXISTS approved_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS rejection_reason VARCHAR(500);

ALTER TABLE approval_requests
    ADD COLUMN IF NOT EXISTS decided_by VARCHAR(120),
    ADD COLUMN IF NOT EXISTS decision_reason VARCHAR(500);

CREATE UNIQUE INDEX uq_approvals_pending_ref
    ON approval_requests(store_id, request_type, reference_id)
    WHERE status = 'PENDING';

CREATE TABLE activity_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    action_type VARCHAR(50) NOT NULL,
    entity_type VARCHAR(50) NOT NULL,
    entity_id UUID,
    actor VARCHAR(120) NOT NULL,
    source VARCHAR(40) NOT NULL,
    correlation_id VARCHAR(80),
    status VARCHAR(20) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_activity_logs_store_created ON activity_logs(store_id, created_at DESC);
CREATE INDEX idx_activity_logs_store_entity ON activity_logs(store_id, entity_type, entity_id);

-- Demo Store Seed (Gupta Kirana)
INSERT INTO stores (id, name, owner_name, preferred_language, po_approval_limit_inr, default_credit_limit_inr, po_confirmation_policy)
VALUES (
    '11111111-1111-1111-1111-111111111111',
    'Gupta Kirana',
    'Rajesh Gupta',
    'hinglish',
    10000.00,
    3500.00,
    'CONFIRM_WITHIN_LIMIT'
)
ON CONFLICT (id) DO NOTHING;

-- Demo Suppliers
INSERT INTO suppliers (id, store_id, name, contact_name, phone, gstin, address)
VALUES
    ('aaaa1111-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'Mahavir Wholesalers', 'Suresh Jain', '+91 98100 11223', '07AABCM1234A1Z5', 'Khari Baoli, Delhi'),
    ('aaaa2222-2222-2222-2222-222222222222', '11111111-1111-1111-1111-111111111111', 'Metro Cash & Carry', 'Anil Kapoor', '+91 98100 44556', '07AABCM5678B1Z2', 'Okhla Industrial Area, Delhi'),
    ('aaaa3333-3333-3333-3333-333333333333', '11111111-1111-1111-1111-111111111111', 'Hindustan Unilever Depot', 'Vikram Mehta', '+91 98100 77889', '07AAACH1004R1Z9', 'Narela Distribution Hub, Delhi')
ON CONFLICT (store_id, name) DO NOTHING;

-- Demo Products (including Maggi multi-variant disambiguation test cases)
INSERT INTO products (id, store_id, sku, name, category, unit_label, unit_price_inr, stock_qty, reorder_level)
VALUES
    ('bbbb1001-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1042', 'Aashirvaad Atta 10kg', 'Staples', 'bag', 410.00, 3, 5),
    ('bbbb1002-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1018', 'Tata Salt 1kg', 'Staples', 'pkt', 28.00, 4, 10),
    ('bbbb1003-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1089', 'Fortune Sunflower Oil 1L', 'Oils', 'pouch', 145.00, 5, 8),
    ('bbbb1004-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1104', 'Amul Taaza Milk 500ml', 'Dairy', 'pkt', 27.00, 28, 10),
    ('bbbb1005-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1055', 'Maggi Masala 70g', 'Instant Noodles', 'pkt', 14.00, 36, 12),
    ('bbbb1006-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1056', 'Maggi Masala 140g', 'Instant Noodles', 'pkt', 28.00, 18, 8),
    ('bbbb1007-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1057', 'Maggi Atta Noodles 80g', 'Instant Noodles', 'pkt', 25.00, 12, 6),
    ('bbbb1008-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1021', 'Parle-G Gold Biscuits 250g', 'Snacks', 'pkt', 30.00, 22, 8),
    ('bbbb1009-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1071', 'Toor Dal 1kg', 'Pulses', 'pkt', 160.00, 15, 6),
    ('bbbb1010-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'SKU-1095', 'Tata Tea Gold 250g', 'Beverages', 'pkt', 140.00, 14, 5)
ON CONFLICT (store_id, sku) DO NOTHING;

-- Product Aliases (Hinglish & common kirana synonyms)
INSERT INTO product_aliases (store_id, product_id, alias)
VALUES
    ('11111111-1111-1111-1111-111111111111', 'bbbb1001-1111-1111-1111-111111111111', 'atta'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1001-1111-1111-1111-111111111111', 'aashirvaad'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1002-1111-1111-1111-111111111111', 'namak'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1003-1111-1111-1111-111111111111', 'tel'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1003-1111-1111-1111-111111111111', 'fortune oil'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1004-1111-1111-1111-111111111111', 'doodh'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1004-1111-1111-1111-111111111111', 'milk'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1005-1111-1111-1111-111111111111', 'chhoti maggi'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1005-1111-1111-1111-111111111111', 'noodles'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1006-1111-1111-1111-111111111111', 'badi maggi'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1007-1111-1111-1111-111111111111', 'atta maggi'),
    ('11111111-1111-1111-1111-111111111111', 'bbbb1008-1111-1111-1111-111111111111', 'biscuit')
ON CONFLICT (store_id, product_id, alias) DO NOTHING;

-- Demo Udhaar Customers + Opening Ledger Entries
INSERT INTO customers (id, store_id, name, shop_name, phone, credit_limit_inr, current_balance_inr, last_paid_at)
VALUES
    ('cccc1001-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'Ramesh Sharma', 'Sharma Stores', '+91 98112 44019', 5000.00, 1200.00, NOW() - INTERVAL '3 days'),
    ('cccc1002-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'Suresh Verma', 'Verma Dairy & Sweets', '+91 98112 55020', 3500.00, 3400.00, NOW() - INTERVAL '5 days'),
    ('cccc1003-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'Anil Mehta', 'Mehta Family', '+91 98112 66031', 4000.00, 1850.00, NOW() - INTERVAL '7 days'),
    ('cccc1004-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'Karan Patel', 'Patel Tea Stall', '+91 98112 77042', 3500.00, 0.00, NOW() - INTERVAL '1 day')
ON CONFLICT (id) DO NOTHING;

INSERT INTO udhaar_ledger_entries (id, store_id, customer_id, entry_type, amount_inr, balance_after_inr, payment_mode, note)
VALUES
    ('dddd1001-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'cccc1001-1111-1111-1111-111111111111', 'CREDIT', 1200.00, 1200.00, 'UDHAAR', 'Opening khata balance'),
    ('dddd1002-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'cccc1002-1111-1111-1111-111111111111', 'CREDIT', 3400.00, 3400.00, 'UDHAAR', 'Opening khata balance'),
    ('dddd1003-1111-1111-1111-111111111111', '11111111-1111-1111-1111-111111111111', 'cccc1003-1111-1111-1111-111111111111', 'CREDIT', 1850.00, 1850.00, 'UDHAAR', 'Opening khata balance')
ON CONFLICT (id) DO NOTHING;
