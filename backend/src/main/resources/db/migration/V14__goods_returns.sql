-- Two ways to take back a receipt, both as new documents:
--   CORRECTION  the receipt was wrong; the goods never arrived. The order waits for them again.
--   RETURN      the goods arrived and were sent back. The order waits again only if a replacement is expected.

ALTER TABLE inventory.stock_movements
    DROP CONSTRAINT stock_movements_source_type_valid,
    ADD CONSTRAINT stock_movements_source_type_valid CHECK (
        source_type IN ('GOODS_RECEIPT','RECEIPT_CORRECTION','SUPPLIER_RETURN'));

ALTER TABLE procurement.document_numbers
    DROP CONSTRAINT document_numbers_type_valid,
    ADD CONSTRAINT document_numbers_type_valid CHECK (document_type IN ('PO','GRN','GRC','RTS'));

-- A receipt line stays as it was posted; only the running total taken back from it moves.
ALTER TABLE procurement.goods_receipt_lines
    ADD COLUMN returned_quantity NUMERIC(20,6) NOT NULL DEFAULT 0,
    ADD CONSTRAINT goods_receipt_lines_not_over_returned CHECK (returned_quantity >= 0 AND returned_quantity <= quantity),
    ADD CONSTRAINT goods_receipt_lines_receipt_line_id_uq UNIQUE (tenant_id, receipt_id, order_line_id, id);
CREATE INDEX goods_receipt_lines_order_line_idx ON procurement.goods_receipt_lines (tenant_id, order_line_id);
GRANT UPDATE (returned_quantity) ON procurement.goods_receipt_lines TO stanford_app;

CREATE TABLE procurement.goods_returns (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id          UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id         UUID        NOT NULL,
    number             TEXT        NOT NULL,
    kind               TEXT        NOT NULL,
    order_id           UUID        NOT NULL,
    receipt_id         UUID        NOT NULL,
    warehouse_id       UUID        NOT NULL,          -- where the goods leave from
    reopens_order      BOOLEAN     NOT NULL,          -- the order waits for these goods again
    returned_at        TIMESTAMPTZ NOT NULL,
    reason             TEXT        NOT NULL,
    supplier_reference TEXT,
    idempotency_key    TEXT        NOT NULL,
    request_hash       TEXT        NOT NULL,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by         UUID        NOT NULL REFERENCES identity.users(id),
    CONSTRAINT goods_returns_kind_valid CHECK (kind IN ('CORRECTION','RETURN')),
    CONSTRAINT goods_returns_correction_reopens CHECK (kind = 'RETURN' OR reopens_order),
    CONSTRAINT goods_returns_reason_given CHECK (btrim(reason) <> ''),
    CONSTRAINT goods_returns_number_uq UNIQUE (tenant_id, company_id, number),
    CONSTRAINT goods_returns_idempotency_uq UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT goods_returns_receipt_id_uq UNIQUE (tenant_id, company_id, receipt_id, id),
    FOREIGN KEY (tenant_id, company_id, order_id, receipt_id)
        REFERENCES procurement.goods_receipts (tenant_id, company_id, order_id, id),
    FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id)
);
CREATE INDEX goods_returns_order_idx ON procurement.goods_returns (tenant_id, order_id);

CREATE TABLE procurement.goods_return_lines (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id      UUID          NOT NULL,
    return_id       UUID          NOT NULL,
    receipt_id      UUID          NOT NULL,
    receipt_line_id UUID          NOT NULL,
    order_line_id   UUID          NOT NULL,
    quantity        NUMERIC(20,6) NOT NULL,
    CONSTRAINT goods_return_lines_quantity_positive CHECK (quantity > 0),
    CONSTRAINT goods_return_lines_once_uq UNIQUE (tenant_id, return_id, receipt_line_id),
    -- receipt_id is in both keys, so the return and the receipt line provably belong to the SAME receipt
    FOREIGN KEY (tenant_id, company_id, receipt_id, return_id)
        REFERENCES procurement.goods_returns (tenant_id, company_id, receipt_id, id),
    FOREIGN KEY (tenant_id, receipt_id, order_line_id, receipt_line_id)
        REFERENCES procurement.goods_receipt_lines (tenant_id, receipt_id, order_line_id, id)
);
CREATE INDEX goods_return_lines_order_line_idx ON procurement.goods_return_lines (tenant_id, order_line_id);

-- ============ Guards ============
CREATE FUNCTION procurement.guard_receipt_line() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF NEW.returned_quantity >= OLD.returned_quantity
        AND (to_jsonb(NEW) - 'returned_quantity') = (to_jsonb(OLD) - 'returned_quantity') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION '% does not allow %', TG_TABLE_NAME, TG_OP USING ERRCODE = 'integrity_constraint_violation';
END $$;
DROP TRIGGER goods_receipt_lines_immutable ON procurement.goods_receipt_lines;
CREATE TRIGGER goods_receipt_lines_guard BEFORE UPDATE ON procurement.goods_receipt_lines
    FOR EACH ROW EXECUTE FUNCTION procurement.guard_receipt_line();
CREATE TRIGGER goods_receipt_lines_no_delete BEFORE DELETE ON procurement.goods_receipt_lines
    FOR EACH ROW EXECUTE FUNCTION procurement.reject_change();

CREATE TRIGGER goods_returns_immutable BEFORE UPDATE OR DELETE ON procurement.goods_returns
    FOR EACH ROW EXECUTE FUNCTION procurement.reject_change();
CREATE TRIGGER goods_returns_no_truncate BEFORE TRUNCATE ON procurement.goods_returns
    FOR EACH STATEMENT EXECUTE FUNCTION procurement.reject_change();
CREATE TRIGGER goods_return_lines_immutable BEFORE UPDATE OR DELETE ON procurement.goods_return_lines
    FOR EACH ROW EXECUTE FUNCTION procurement.reject_change();
CREATE TRIGGER goods_return_lines_no_truncate BEFORE TRUNCATE ON procurement.goods_return_lines
    FOR EACH STATEMENT EXECUTE FUNCTION procurement.reject_change();

-- As in V13, plus the steps back that a correction or a return with replacement can cause.
CREATE OR REPLACE FUNCTION procurement.guard_order() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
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
            ('PARTIALLY_RECEIVED','RECEIVED'), ('PARTIALLY_RECEIVED','CLOSED'), ('PARTIALLY_RECEIVED','APPROVED'),
            ('RECEIVED','CLOSED'), ('RECEIVED','PARTIALLY_RECEIVED'), ('RECEIVED','APPROVED'))) THEN
        RAISE EXCEPTION 'purchase order cannot go from % to %', OLD.status, NEW.status
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;

-- received_quantity may now also go down, once something has been received. The check below decides by how much.
CREATE OR REPLACE FUNCTION procurement.guard_order_line() RETURNS trigger LANGUAGE plpgsql AS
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
    IF TG_OP = 'UPDATE'
        AND (to_jsonb(NEW) - 'received_quantity') = (to_jsonb(OLD) - 'received_quantity')
        AND ((NEW.received_quantity >= OLD.received_quantity AND order_status IN ('APPROVED','PARTIALLY_RECEIVED'))
          OR (NEW.received_quantity < OLD.received_quantity
              AND order_status IN ('PARTIALLY_RECEIVED','RECEIVED','CLOSED'))) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'the lines of an approved purchase order are frozen' USING ERRCODE = 'integrity_constraint_violation';
END $$;

-- The running totals must equal the documents behind them. Checked at commit, when every row is in place.
CREATE FUNCTION procurement.check_received_totals() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    -- receipt and return lines name their order line; an order line is its own
    line_id UUID := COALESCE((to_jsonb(NEW) ->> 'order_line_id')::uuid, NEW.id);
BEGIN
    IF EXISTS (
        SELECT 1 FROM procurement.purchase_order_lines l
         WHERE l.tenant_id = NEW.tenant_id AND l.id = line_id
           AND l.received_quantity <>
               (SELECT COALESCE(sum(r.quantity), 0) FROM procurement.goods_receipt_lines r
                 WHERE r.tenant_id = l.tenant_id AND r.order_line_id = l.id)
             - (SELECT COALESCE(sum(b.quantity), 0) FROM procurement.goods_return_lines b
                  JOIN procurement.goods_returns g ON g.tenant_id = b.tenant_id AND g.id = b.return_id
                 WHERE b.tenant_id = l.tenant_id AND b.order_line_id = l.id AND g.reopens_order))
    OR EXISTS (
        SELECT 1 FROM procurement.goods_receipt_lines r
         WHERE r.tenant_id = NEW.tenant_id AND r.order_line_id = line_id
           AND r.returned_quantity <>
               (SELECT COALESCE(sum(b.quantity), 0) FROM procurement.goods_return_lines b
                 WHERE b.tenant_id = r.tenant_id AND b.order_line_id = line_id AND b.receipt_line_id = r.id)) THEN
        RAISE EXCEPTION 'received quantities do not match the receipts and returns'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER purchase_order_lines_totals AFTER UPDATE OF received_quantity ON procurement.purchase_order_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION procurement.check_received_totals();
CREATE CONSTRAINT TRIGGER goods_receipt_lines_totals AFTER INSERT OR UPDATE ON procurement.goods_receipt_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION procurement.check_received_totals();
CREATE CONSTRAINT TRIGGER goods_return_lines_totals AFTER INSERT ON procurement.goods_return_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION procurement.check_received_totals();

REVOKE UPDATE, DELETE ON procurement.goods_returns, procurement.goods_return_lines FROM stanford_app;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['goods_returns','goods_return_lines'] LOOP
        EXECUTE format('ALTER TABLE procurement.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE procurement.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY %I ON procurement.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
            t || '_tenant', t);
    END LOOP;
END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
    ('procurement.return.post', 'procurement', 'Correct goods receipts and return goods to suppliers');
