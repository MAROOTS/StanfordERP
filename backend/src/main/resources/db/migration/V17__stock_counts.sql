-- ============ Stock counts: what is really on the shelves, and the corrections that follow ============
-- A count belongs to one warehouse. Each line keeps what the system said at the moment it was counted, so what gets
-- posted is the difference: goods may keep moving while people count. See ADR-0007.
ALTER TABLE platform.document_numbers
    DROP CONSTRAINT document_numbers_type_valid,
    ADD CONSTRAINT document_numbers_type_valid CHECK (document_type IN ('PO','GRN','GRC','RTS','QT','SO','SHP','SC'));

ALTER TABLE inventory.stock_movements
    DROP CONSTRAINT stock_movements_source_type_valid,
    ADD CONSTRAINT stock_movements_source_type_valid CHECK (
        source_type IN ('GOODS_RECEIPT','RECEIPT_CORRECTION','SUPPLIER_RETURN','SHIPMENT','STOCK_COUNT'));

-- Inventory rules per company. No row means the defaults.
CREATE TABLE inventory.settings (
    tenant_id                 UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id                UUID        NOT NULL,
    allow_self_count_approval BOOLEAN     NOT NULL DEFAULT false,
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by                UUID        NOT NULL REFERENCES identity.users(id),
    version                   BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (tenant_id, company_id),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);

CREATE TABLE inventory.stock_counts (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id       UUID        NOT NULL,
    number           TEXT        NOT NULL,
    warehouse_id     UUID        NOT NULL,
    category_id      UUID,                              -- the sheet began with this category only
    reason           TEXT        NOT NULL,              -- why it is being counted; carried onto the movements
    status           TEXT        NOT NULL DEFAULT 'COUNTING',
    submitted_by     UUID        REFERENCES identity.users(id),
    submitted_at     TIMESTAMPTZ,
    approved_by      UUID        REFERENCES identity.users(id),
    approved_at      TIMESTAMPTZ,
    self_approved    BOOLEAN     NOT NULL DEFAULT false,
    sent_back_reason TEXT,                              -- why it was last sent back to be counted again
    end_reason       TEXT,                              -- why it was cancelled
    idempotency_key  TEXT        NOT NULL,
    request_hash     TEXT        NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by       UUID        NOT NULL REFERENCES identity.users(id),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by       UUID        NOT NULL REFERENCES identity.users(id),
    version          BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT stock_counts_status_valid CHECK (status IN ('COUNTING','SUBMITTED','POSTED','CANCELLED')),
    CONSTRAINT stock_counts_submission_matches_status CHECK (
        num_nonnulls(submitted_by, submitted_at) = CASE WHEN status IN ('SUBMITTED','POSTED') THEN 2 ELSE 0 END),
    CONSTRAINT stock_counts_approval_matches_status CHECK (
        num_nonnulls(approved_by, approved_at) = CASE WHEN status = 'POSTED' THEN 2 ELSE 0 END),
    CONSTRAINT stock_counts_cancellation_explained CHECK ((status = 'CANCELLED') = (end_reason IS NOT NULL)),
    -- Whoever submitted it cannot approve it, unless it is openly marked. The guard below covers whoever counted.
    CONSTRAINT stock_counts_separation_of_duties CHECK (approved_by IS NULL OR self_approved OR approved_by <> submitted_by),
    CONSTRAINT stock_counts_company_id_uq UNIQUE (tenant_id, company_id, id),
    CONSTRAINT stock_counts_number_uq UNIQUE (tenant_id, company_id, number),
    CONSTRAINT stock_counts_idempotency_uq UNIQUE (tenant_id, idempotency_key),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id),
    FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, category_id) REFERENCES inventory.product_categories (tenant_id, company_id, id)
);
-- Two open counts of one warehouse would each find, and each correct, the same difference.
CREATE UNIQUE INDEX stock_counts_one_open_uq ON inventory.stock_counts (tenant_id, company_id, warehouse_id)
    WHERE status IN ('COUNTING','SUBMITTED');
CREATE INDEX stock_counts_time_idx ON inventory.stock_counts (tenant_id, company_id, created_at DESC, id DESC);

CREATE TABLE inventory.stock_count_lines (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id     UUID          NOT NULL,
    count_id       UUID          NOT NULL,
    product_id     UUID          NOT NULL,
    counted        NUMERIC(20,6),                       -- all five are empty until somebody counts it
    expected       NUMERIC(20,6),                       -- on hand, according to the system, at that moment
    value_entry_no BIGINT,                              -- the product's last value entry then: tells which later ones it missed
    counted_by     UUID          REFERENCES identity.users(id),
    counted_at     TIMESTAMPTZ,
    note           TEXT,
    version        BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT stock_count_lines_count_complete CHECK (
        num_nonnulls(counted, expected, value_entry_no, counted_by, counted_at) IN (0, 5)),
    CONSTRAINT stock_count_lines_quantities_valid CHECK (counted >= 0 AND expected >= 0),
    CONSTRAINT stock_count_lines_product_uq UNIQUE (tenant_id, count_id, product_id),
    FOREIGN KEY (tenant_id, company_id, count_id) REFERENCES inventory.stock_counts (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, product_id) REFERENCES inventory.products (tenant_id, company_id, id)
);

-- ============ Guards ============
CREATE FUNCTION inventory.reject_count_change() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    RAISE EXCEPTION '% does not allow %', TG_TABLE_NAME, TG_OP USING ERRCODE = 'integrity_constraint_violation';
END $$;

CREATE FUNCTION inventory.guard_count() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    lifecycle CONSTANT text[] := ARRAY['status','submitted_by','submitted_at','approved_by','approved_at','self_approved',
                                       'sent_back_reason','end_reason','updated_at','updated_by','version'];
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'COUNTING' THEN
            RAISE EXCEPTION 'stock counts start as COUNTING' USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        RETURN NEW;
    END IF;
    IF (to_jsonb(NEW) - lifecycle) IS DISTINCT FROM (to_jsonb(OLD) - lifecycle) THEN
        RAISE EXCEPTION 'what a stock count covers cannot change' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (OLD.status, NEW.status) NOT IN (('COUNTING','SUBMITTED'), ('COUNTING','CANCELLED'),
                                        ('SUBMITTED','COUNTING'), ('SUBMITTED','POSTED')) THEN
        RAISE EXCEPTION 'stock count cannot go from % to %', OLD.status, NEW.status
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.status = 'POSTED' THEN
        IF (NEW.submitted_by, NEW.submitted_at) IS DISTINCT FROM (OLD.submitted_by, OLD.submitted_at) THEN
            RAISE EXCEPTION 'a submission cannot be rewritten' USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        IF NOT NEW.self_approved AND EXISTS (
            SELECT 1 FROM inventory.stock_count_lines l
             WHERE l.tenant_id = NEW.tenant_id AND l.count_id = NEW.id AND l.counted_by = NEW.approved_by) THEN
            RAISE EXCEPTION 'whoever counted cannot approve the count' USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_counts_guard BEFORE INSERT OR UPDATE ON inventory.stock_counts
    FOR EACH ROW EXECUTE FUNCTION inventory.guard_count();
CREATE TRIGGER stock_counts_no_delete BEFORE DELETE ON inventory.stock_counts
    FOR EACH ROW EXECUTE FUNCTION inventory.reject_count_change();

-- Quantities may change only while people are counting.
CREATE FUNCTION inventory.guard_count_line() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF TG_OP = 'UPDATE' AND (NEW.id, NEW.tenant_id, NEW.company_id, NEW.count_id, NEW.product_id)
            IS DISTINCT FROM (OLD.id, OLD.tenant_id, OLD.company_id, OLD.count_id, OLD.product_id) THEN
        RAISE EXCEPTION 'a count line cannot become another one' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM inventory.stock_counts c
                    WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.count_id AND c.status = 'COUNTING') THEN
        RAISE EXCEPTION 'the lines of a submitted stock count are frozen' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_count_lines_guard BEFORE INSERT OR UPDATE ON inventory.stock_count_lines
    FOR EACH ROW EXECUTE FUNCTION inventory.guard_count_line();
CREATE TRIGGER stock_count_lines_no_delete BEFORE DELETE ON inventory.stock_count_lines
    FOR EACH ROW EXECUTE FUNCTION inventory.reject_count_change();

-- A posted count and the ledger must say the same. Checked at commit from both sides: every difference has its
-- movement, and every movement in the name of a count is one of its differences.
CREATE FUNCTION inventory.check_count_posted() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF EXISTS (
        SELECT 1 FROM inventory.stock_count_lines l
         WHERE l.tenant_id = NEW.tenant_id AND l.count_id = NEW.id AND l.counted <> l.expected
           AND NOT EXISTS (SELECT 1 FROM inventory.stock_movements m
                            WHERE m.tenant_id = l.tenant_id AND m.source_type = 'STOCK_COUNT' AND m.source_line_id = l.id)) THEN
        RAISE EXCEPTION 'a posted stock count must correct every difference' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_counts_posted AFTER UPDATE ON inventory.stock_counts
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.status = 'POSTED') EXECUTE FUNCTION inventory.check_count_posted();

CREATE FUNCTION inventory.check_count_movement() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM inventory.stock_count_lines l
          JOIN inventory.stock_counts c ON c.tenant_id = l.tenant_id AND c.id = l.count_id
         WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.source_line_id AND c.id = NEW.source_id AND c.status = 'POSTED'
           AND c.number = NEW.source_number AND c.warehouse_id = NEW.warehouse_id AND l.product_id = NEW.product_id
           AND NEW.movement_type = 'ADJUSTMENT' AND NEW.quantity = l.counted - l.expected) THEN
        RAISE EXCEPTION 'a movement does not match its stock count' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_movements_match_count AFTER INSERT ON inventory.stock_movements
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.source_type = 'STOCK_COUNT')
    EXECUTE FUNCTION inventory.check_count_movement();

REVOKE DELETE ON inventory.settings, inventory.stock_counts, inventory.stock_count_lines FROM stanford_app;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['settings','stock_counts','stock_count_lines'] LOOP
        EXECUTE format('ALTER TABLE inventory.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE inventory.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY %I ON inventory.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
            t || '_tenant', t);
    END LOOP;
END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
    ('inventory.count.read',      'inventory', 'View stock counts'),
    ('inventory.count.record',    'inventory', 'Start stock counts, enter what was counted, submit and cancel them'),
    ('inventory.count.approve',   'inventory', 'Approve stock counts made by someone else, which corrects the stock'),
    ('inventory.settings.manage', 'inventory', 'Change inventory rules: self-approval of stock counts');
