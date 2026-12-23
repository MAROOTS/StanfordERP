-- ============ The ledger learns where a movement came from, and what it cost ============
-- Additive: older movements simply have no source. Ledger rows can never be edited, so the cost must be captured
-- when stock arrives; it could not be filled in later.
ALTER TABLE inventory.stock_movements
    ADD COLUMN source_type    TEXT,
    ADD COLUMN source_id      UUID,             -- the document
    ADD COLUMN source_line_id UUID,             -- the line of that document
    ADD COLUMN source_number  TEXT,             -- the document's legal number, for display
    ADD COLUMN unit_cost      NUMERIC(28,10),   -- per base unit, in the company's base currency, excluding tax
    ADD CONSTRAINT stock_movements_source_type_valid CHECK (source_type IN ('GOODS_RECEIPT')),
    ADD CONSTRAINT stock_movements_source_complete CHECK (
        num_nonnulls(source_type, source_id, source_line_id, source_number) IN (0, 4)),
    ADD CONSTRAINT stock_movements_unit_cost_valid CHECK (unit_cost >= 0);
-- One document line posts at most once, whatever the application does.
CREATE UNIQUE INDEX stock_movements_source_line_uq ON inventory.stock_movements (tenant_id, source_type, source_line_id)
    WHERE source_line_id IS NOT NULL;

-- ============ Purchasing rules per company. No row means the defaults. ============
CREATE TABLE procurement.settings (
    tenant_id            UUID         NOT NULL REFERENCES platform.tenants(id),
    company_id           UUID         NOT NULL,
    allow_self_approval  BOOLEAN      NOT NULL DEFAULT false,
    over_receipt_percent NUMERIC(5,2) NOT NULL DEFAULT 0,
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by           UUID         NOT NULL REFERENCES identity.users(id),
    version              BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (tenant_id, company_id),
    CONSTRAINT settings_over_receipt_valid CHECK (over_receipt_percent BETWEEN 0 AND 100),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);

-- ============ Gapless document numbers ============
-- A counter row, not a sequence: a sequence keeps its increment when the transaction rolls back and leaves a gap.
-- period is the calendar year until fiscal years exist (accounting core).
CREATE TABLE procurement.document_numbers (
    tenant_id     UUID   NOT NULL REFERENCES platform.tenants(id),
    company_id    UUID   NOT NULL,
    document_type TEXT   NOT NULL,
    period        INT    NOT NULL,
    last_number   BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, company_id, document_type, period),
    CONSTRAINT document_numbers_type_valid CHECK (document_type IN ('PO','GRN')),
    CONSTRAINT document_numbers_positive CHECK (last_number > 0),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);

-- ============ Purchase orders ============
CREATE TABLE procurement.purchase_orders (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL REFERENCES platform.tenants(id),
    company_id      UUID           NOT NULL,
    number          TEXT           NOT NULL,
    supplier_id     UUID           NOT NULL,
    warehouse_id    UUID           NOT NULL,          -- where delivery is expected
    currency        CHAR(3)        NOT NULL,
    exchange_rate   NUMERIC(20,10) NOT NULL,          -- base currency units per 1 unit of the order currency
    order_date      DATE           NOT NULL,
    expected_date   DATE,
    note            TEXT,
    status          TEXT           NOT NULL DEFAULT 'DRAFT',
    approved_by     UUID           REFERENCES identity.users(id),
    approved_at     TIMESTAMPTZ,
    self_approved   BOOLEAN        NOT NULL DEFAULT false,
    end_reason      TEXT,                             -- why it was cancelled or closed
    idempotency_key TEXT           NOT NULL,
    request_hash    TEXT           NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID           NOT NULL REFERENCES identity.users(id),
    edited_by       UUID           NOT NULL REFERENCES identity.users(id),   -- last to change the content
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_by      UUID           NOT NULL REFERENCES identity.users(id),
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT purchase_orders_status_valid CHECK (
        status IN ('DRAFT','APPROVED','PARTIALLY_RECEIVED','RECEIVED','CLOSED','CANCELLED')),
    CONSTRAINT purchase_orders_currency_valid CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT purchase_orders_rate_positive CHECK (exchange_rate > 0),
    CONSTRAINT purchase_orders_dates_valid CHECK (expected_date IS NULL OR expected_date >= order_date),
    CONSTRAINT purchase_orders_approval_complete CHECK ((approved_by IS NULL) = (approved_at IS NULL)),
    CONSTRAINT purchase_orders_approval_matches_status CHECK (
        CASE WHEN status = 'DRAFT' THEN approved_by IS NULL
             WHEN status = 'CANCELLED' THEN true
             ELSE approved_by IS NOT NULL END),
    -- Separation of duties: whoever prepared the order cannot approve it, unless it is openly marked as self-approved.
    CONSTRAINT purchase_orders_separation_of_duties CHECK (
        approved_by IS NULL OR self_approved OR (approved_by <> created_by AND approved_by <> edited_by)),
    CONSTRAINT purchase_orders_tenant_company_id_uq UNIQUE (tenant_id, company_id, id),
    CONSTRAINT purchase_orders_number_uq UNIQUE (tenant_id, company_id, number),
    CONSTRAINT purchase_orders_idempotency_uq UNIQUE (tenant_id, idempotency_key),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id),
    FOREIGN KEY (tenant_id, company_id, supplier_id) REFERENCES procurement.suppliers (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id)
);
CREATE INDEX purchase_orders_time_idx ON procurement.purchase_orders (tenant_id, company_id, created_at DESC, id DESC);
CREATE INDEX purchase_orders_supplier_idx ON procurement.purchase_orders (tenant_id, company_id, supplier_id);

CREATE TABLE procurement.purchase_order_lines (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id        UUID          NOT NULL,
    order_id          UUID          NOT NULL,
    line_no           INT           NOT NULL,
    product_id        UUID          NOT NULL,
    description       TEXT,
    quantity          NUMERIC(20,6) NOT NULL,         -- in the product's base unit, like the ledger
    unit_price        NUMERIC(20,6) NOT NULL,         -- order currency, excluding tax
    tax_percent       NUMERIC(7,4)  NOT NULL DEFAULT 0,
    net_amount        NUMERIC(30,6) NOT NULL,         -- rounded to the currency's decimals
    tax_amount        NUMERIC(30,6) NOT NULL,
    max_receivable    NUMERIC(20,6),                  -- quantity plus the tolerance, fixed at approval
    received_quantity NUMERIC(20,6) NOT NULL DEFAULT 0,
    CONSTRAINT purchase_order_lines_no_positive CHECK (line_no > 0),
    CONSTRAINT purchase_order_lines_quantity_positive CHECK (quantity > 0),
    CONSTRAINT purchase_order_lines_amounts_valid CHECK (unit_price >= 0 AND net_amount >= 0 AND tax_amount >= 0),
    CONSTRAINT purchase_order_lines_tax_valid CHECK (tax_percent BETWEEN 0 AND 100),
    CONSTRAINT purchase_order_lines_max_valid CHECK (max_receivable >= quantity),
    -- The over-receipt rule, enforced by the database itself. Not approved yet: nothing may be received.
    CONSTRAINT purchase_order_lines_not_over_received CHECK (
        received_quantity >= 0 AND received_quantity <= COALESCE(max_receivable, 0)),
    CONSTRAINT purchase_order_lines_no_uq UNIQUE (tenant_id, order_id, line_no),
    CONSTRAINT purchase_order_lines_order_id_uq UNIQUE (tenant_id, company_id, order_id, id),
    FOREIGN KEY (tenant_id, company_id, order_id) REFERENCES procurement.purchase_orders (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, product_id) REFERENCES inventory.products (tenant_id, company_id, id)
);

-- ============ Goods receipts: append-only, like the ledger they post to ============
CREATE TABLE procurement.goods_receipts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id      UUID        NOT NULL,
    number          TEXT        NOT NULL,
    order_id        UUID        NOT NULL,
    warehouse_id    UUID        NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL,
    delivery_note   TEXT,
    note            TEXT,
    idempotency_key TEXT        NOT NULL,
    request_hash    TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      UUID        NOT NULL REFERENCES identity.users(id),
    CONSTRAINT goods_receipts_number_uq UNIQUE (tenant_id, company_id, number),
    CONSTRAINT goods_receipts_idempotency_uq UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT goods_receipts_order_id_uq UNIQUE (tenant_id, company_id, order_id, id),
    FOREIGN KEY (tenant_id, company_id, order_id) REFERENCES procurement.purchase_orders (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id)
);

CREATE TABLE procurement.goods_receipt_lines (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID           NOT NULL REFERENCES platform.tenants(id),
    company_id    UUID           NOT NULL,
    order_id      UUID           NOT NULL,
    receipt_id    UUID           NOT NULL,
    order_line_id UUID           NOT NULL,
    quantity      NUMERIC(20,6)  NOT NULL,
    unit_cost     NUMERIC(28,10) NOT NULL,            -- base currency, excluding tax
    CONSTRAINT goods_receipt_lines_quantity_positive CHECK (quantity > 0),
    CONSTRAINT goods_receipt_lines_cost_valid CHECK (unit_cost >= 0),
    CONSTRAINT goods_receipt_lines_once_uq UNIQUE (tenant_id, receipt_id, order_line_id),
    -- order_id is in both keys, so the receipt and the order line provably belong to the SAME order
    FOREIGN KEY (tenant_id, company_id, order_id, receipt_id)
        REFERENCES procurement.goods_receipts (tenant_id, company_id, order_id, id),
    FOREIGN KEY (tenant_id, company_id, order_id, order_line_id)
        REFERENCES procurement.purchase_order_lines (tenant_id, company_id, order_id, id)
);

-- ============ Guards ============
CREATE FUNCTION procurement.reject_change() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    RAISE EXCEPTION '% does not allow %', TG_TABLE_NAME, TG_OP USING ERRCODE = 'integrity_constraint_violation';
END $$;

CREATE FUNCTION procurement.guard_order() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    -- the only things that may move once an order has left DRAFT
    lifecycle CONSTANT text[] := ARRAY['status','approved_by','approved_at','self_approved','end_reason',
                                       'updated_at','updated_by','version'];
    fixed     CONSTANT text[] := ARRAY['id','tenant_id','company_id','number','idempotency_key','request_hash',
                                       'created_at','created_by'];
    k text;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' THEN
            RAISE EXCEPTION 'purchase orders start as DRAFT' USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        RETURN NEW;
    END IF;

    FOREACH k IN ARRAY fixed LOOP
        IF to_jsonb(NEW) -> k IS DISTINCT FROM to_jsonb(OLD) -> k THEN
            RAISE EXCEPTION 'purchase order % cannot change', k USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END LOOP;

    IF OLD.status <> 'DRAFT' AND (to_jsonb(NEW) - lifecycle) IS DISTINCT FROM (to_jsonb(OLD) - lifecycle) THEN
        RAISE EXCEPTION 'an approved purchase order is frozen' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.status <> 'DRAFT' AND (NEW.approved_by, NEW.approved_at, NEW.self_approved)
            IS DISTINCT FROM (OLD.approved_by, OLD.approved_at, OLD.self_approved) THEN
        RAISE EXCEPTION 'an approval cannot be rewritten' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (NEW.status = OLD.status AND OLD.status IN ('CLOSED','CANCELLED'))
        OR (NEW.status <> OLD.status AND (OLD.status, NEW.status) NOT IN (
            ('DRAFT','APPROVED'), ('DRAFT','CANCELLED'),
            ('APPROVED','CANCELLED'), ('APPROVED','PARTIALLY_RECEIVED'), ('APPROVED','RECEIVED'),
            ('PARTIALLY_RECEIVED','RECEIVED'), ('PARTIALLY_RECEIVED','CLOSED'),
            ('RECEIVED','CLOSED'))) THEN
        RAISE EXCEPTION 'purchase order cannot go from % to %', OLD.status, NEW.status
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER purchase_orders_guard BEFORE INSERT OR UPDATE ON procurement.purchase_orders
    FOR EACH ROW EXECUTE FUNCTION procurement.guard_order();
CREATE TRIGGER purchase_orders_no_delete BEFORE DELETE ON procurement.purchase_orders
    FOR EACH ROW EXECUTE FUNCTION procurement.reject_change();

-- Lines are free to change while the order is a draft. After that only received_quantity moves, and only upwards.
CREATE FUNCTION procurement.guard_order_line() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    line         procurement.purchase_order_lines;
    order_status text;
BEGIN
    line := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
    IF TG_OP = 'UPDATE' AND NEW.order_id <> OLD.order_id THEN
        RAISE EXCEPTION 'a line cannot move to another order' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    SELECT status INTO order_status FROM procurement.purchase_orders
     WHERE tenant_id = line.tenant_id AND id = line.order_id;
    IF order_status = 'DRAFT' THEN
        RETURN line;
    END IF;
    IF TG_OP = 'UPDATE' AND order_status IN ('APPROVED','PARTIALLY_RECEIVED')
        AND NEW.received_quantity >= OLD.received_quantity
        AND (to_jsonb(NEW) - 'received_quantity') = (to_jsonb(OLD) - 'received_quantity') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'the lines of an approved purchase order are frozen' USING ERRCODE = 'integrity_constraint_violation';
END $$;
CREATE TRIGGER purchase_order_lines_guard BEFORE INSERT OR UPDATE OR DELETE ON procurement.purchase_order_lines
    FOR EACH ROW EXECUTE FUNCTION procurement.guard_order_line();

CREATE TRIGGER goods_receipts_immutable BEFORE UPDATE OR DELETE ON procurement.goods_receipts
    FOR EACH ROW EXECUTE FUNCTION procurement.reject_change();
CREATE TRIGGER goods_receipts_no_truncate BEFORE TRUNCATE ON procurement.goods_receipts
    FOR EACH STATEMENT EXECUTE FUNCTION procurement.reject_change();
CREATE TRIGGER goods_receipt_lines_immutable BEFORE UPDATE OR DELETE ON procurement.goods_receipt_lines
    FOR EACH ROW EXECUTE FUNCTION procurement.reject_change();
CREATE TRIGGER goods_receipt_lines_no_truncate BEFORE TRUNCATE ON procurement.goods_receipt_lines
    FOR EACH STATEMENT EXECUTE FUNCTION procurement.reject_change();

REVOKE DELETE ON procurement.settings, procurement.document_numbers, procurement.purchase_orders FROM stanford_app;
REVOKE UPDATE, DELETE ON procurement.goods_receipts, procurement.goods_receipt_lines FROM stanford_app;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['settings','document_numbers','purchase_orders','purchase_order_lines',
                             'goods_receipts','goods_receipt_lines'] LOOP
        EXECUTE format('ALTER TABLE procurement.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE procurement.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY %I ON procurement.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
            t || '_tenant', t);
    END LOOP;
END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
    ('procurement.order.read',      'procurement', 'View purchase orders and goods receipts'),
    ('procurement.order.manage',    'procurement', 'Create, edit, cancel and close purchase orders'),
    ('procurement.order.approve',   'procurement', 'Approve purchase orders prepared by someone else'),
    ('procurement.receipt.post',    'procurement', 'Receive goods against purchase orders'),
    ('procurement.settings.manage', 'procurement', 'Change purchasing rules: self-approval and over-receipt');
