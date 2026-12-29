-- ============ Batches and serial numbers ============
-- A lot is either: a batch holds any quantity and may expire; a serial number is one single unit. Movements of a tracked
-- product say which lots moved, and those must add up to the movement. See ADR-0008.
ALTER TABLE inventory.products
    ADD CONSTRAINT products_tracking_uq UNIQUE (tenant_id, company_id, id, tracking);

CREATE TABLE inventory.lots (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id UUID        NOT NULL,
    product_id UUID        NOT NULL,
    tracking   TEXT        NOT NULL,                    -- the product's own, so it cannot change once it has lots
    code       TEXT        NOT NULL,                    -- the batch or serial number, in capitals
    expires_on DATE,                                    -- the last day it may be sold
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID        NOT NULL REFERENCES identity.users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID        NOT NULL REFERENCES identity.users(id),
    version    BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT lots_tracking_valid CHECK (tracking IN ('BATCH','SERIAL')),
    CONSTRAINT lots_code_valid CHECK (code = upper(btrim(code)) AND length(code) BETWEEN 1 AND 60),
    CONSTRAINT lots_only_batches_expire CHECK (tracking = 'BATCH' OR expires_on IS NULL),
    CONSTRAINT lots_code_uq UNIQUE (tenant_id, company_id, product_id, code),
    CONSTRAINT lots_product_id_uq UNIQUE (tenant_id, company_id, product_id, id),
    CONSTRAINT lots_tracking_uq UNIQUE (tenant_id, company_id, product_id, id, tracking),
    FOREIGN KEY (tenant_id, company_id, product_id, tracking) REFERENCES inventory.products (tenant_id, company_id, id, tracking)
);

-- Which lots a movement moved. Append-only, like the ledger it belongs to. Signed like the movement.
CREATE TABLE inventory.stock_movement_lots (
    tenant_id   UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id  UUID          NOT NULL,
    product_id  UUID          NOT NULL,
    movement_id UUID          NOT NULL,
    lot_id      UUID          NOT NULL,
    quantity    NUMERIC(20,6) NOT NULL,
    PRIMARY KEY (tenant_id, movement_id, lot_id),
    CONSTRAINT stock_movement_lots_quantity_nonzero CHECK (quantity <> 0),
    FOREIGN KEY (tenant_id, company_id, product_id, movement_id)
        REFERENCES inventory.stock_movements (tenant_id, company_id, product_id, id),
    FOREIGN KEY (tenant_id, company_id, product_id, lot_id) REFERENCES inventory.lots (tenant_id, company_id, product_id, id)
);
CREATE INDEX stock_movement_lots_lot_idx ON inventory.stock_movement_lots (tenant_id, lot_id);

-- Where each lot is now. The row goes with its last unit, so this holds only what is in stock.
CREATE TABLE inventory.stock_lot_balances (
    tenant_id    UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id   UUID          NOT NULL,
    product_id   UUID          NOT NULL,
    warehouse_id UUID          NOT NULL,
    lot_id       UUID          NOT NULL,
    tracking     TEXT          NOT NULL,
    on_hand      NUMERIC(20,6) NOT NULL,
    PRIMARY KEY (tenant_id, company_id, product_id, warehouse_id, lot_id),
    CONSTRAINT stock_lot_balances_positive CHECK (on_hand > 0),
    CONSTRAINT stock_lot_balances_serial_single CHECK (tracking <> 'SERIAL' OR on_hand = 1),
    FOREIGN KEY (tenant_id, company_id, product_id, warehouse_id)
        REFERENCES inventory.stock_balances (tenant_id, company_id, product_id, warehouse_id),
    FOREIGN KEY (tenant_id, company_id, product_id, lot_id, tracking)
        REFERENCES inventory.lots (tenant_id, company_id, product_id, id, tracking)
);
-- One unit cannot be in two places.
CREATE UNIQUE INDEX stock_lot_balances_serial_once_uq ON inventory.stock_lot_balances (tenant_id, lot_id) WHERE tracking = 'SERIAL';
CREATE INDEX stock_lot_balances_lot_idx ON inventory.stock_lot_balances (tenant_id, lot_id);

-- ============ What has expired is on hand, but cannot be promised or sold ============
CREATE FUNCTION inventory.local_date(company UUID, moment TIMESTAMPTZ) RETURNS date LANGUAGE sql STABLE AS
$$ SELECT (moment AT TIME ZONE c.timezone)::date FROM organization.companies c WHERE c.id = company $$;

CREATE FUNCTION inventory.expired_quantity(tenant UUID, company UUID, product UUID, warehouse UUID) RETURNS numeric LANGUAGE sql STABLE AS
$$
    SELECT COALESCE(sum(b.on_hand), 0) FROM inventory.stock_lot_balances b
      JOIN inventory.lots t ON t.tenant_id = b.tenant_id AND t.id = b.lot_id
     WHERE b.tenant_id = tenant AND b.company_id = company AND b.product_id = product AND b.warehouse_id = warehouse
       AND t.expires_on < inventory.local_date(company, now())
$$;

-- ============ Stock counts: a tracked product has a line for each lot ============
ALTER TABLE inventory.stock_count_lines
    ADD COLUMN lot_id UUID,
    DROP CONSTRAINT stock_count_lines_product_uq,
    ADD CONSTRAINT stock_count_lines_product_uq UNIQUE NULLS NOT DISTINCT (tenant_id, count_id, product_id, lot_id),
    ADD FOREIGN KEY (tenant_id, company_id, product_id, lot_id) REFERENCES inventory.lots (tenant_id, company_id, product_id, id);

CREATE OR REPLACE FUNCTION inventory.guard_count_line() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF TG_OP = 'UPDATE' AND (NEW.id, NEW.tenant_id, NEW.company_id, NEW.count_id, NEW.product_id, NEW.lot_id)
            IS DISTINCT FROM (OLD.id, OLD.tenant_id, OLD.company_id, OLD.count_id, OLD.product_id, OLD.lot_id) THEN
        RAISE EXCEPTION 'a count line cannot become another one' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM inventory.stock_counts c
                    WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.count_id AND c.status = 'COUNTING') THEN
        RAISE EXCEPTION 'the lines of a submitted stock count are frozen' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF TG_OP = 'INSERT' AND (NEW.lot_id IS NULL) <> EXISTS (
        SELECT 1 FROM inventory.products p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.product_id AND p.tracking = 'NONE') THEN
        RAISE EXCEPTION 'a count line names a lot exactly when its product is tracked' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION inventory.check_count_movement() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM inventory.stock_count_lines l
          JOIN inventory.stock_counts c ON c.tenant_id = l.tenant_id AND c.id = l.count_id
         WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.source_line_id AND c.id = NEW.source_id AND c.status = 'POSTED'
           AND c.number = NEW.source_number AND c.warehouse_id = NEW.warehouse_id AND l.product_id = NEW.product_id
           AND NEW.movement_type = 'ADJUSTMENT' AND NEW.quantity = l.counted - l.expected
           AND NOT EXISTS (SELECT 1 FROM inventory.stock_movement_lots x
                            WHERE x.tenant_id = NEW.tenant_id AND x.movement_id = NEW.id AND x.lot_id IS DISTINCT FROM l.lot_id)) THEN
        RAISE EXCEPTION 'a movement does not match its stock count' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;

-- ============ Guards ============
CREATE FUNCTION inventory.guard_lot() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    changing CONSTANT text[] := ARRAY['expires_on','updated_at','updated_by','version'];
BEGIN
    IF TG_OP = 'UPDATE' AND (to_jsonb(NEW) - changing) = (to_jsonb(OLD) - changing) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'only the expiry date of a lot can change' USING ERRCODE = 'integrity_constraint_violation';
END $$;
CREATE TRIGGER lots_guard BEFORE UPDATE OR DELETE ON inventory.lots
    FOR EACH ROW EXECUTE FUNCTION inventory.guard_lot();

CREATE FUNCTION inventory.reject_lot_history_change() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    RAISE EXCEPTION 'stock_movement_lots is append-only: % is not allowed', TG_OP USING ERRCODE = 'integrity_constraint_violation';
END $$;
CREATE TRIGGER stock_movement_lots_immutable BEFORE UPDATE OR DELETE ON inventory.stock_movement_lots
    FOR EACH ROW EXECUTE FUNCTION inventory.reject_lot_history_change();
CREATE TRIGGER stock_movement_lots_no_truncate BEFORE TRUNCATE ON inventory.stock_movement_lots
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.reject_lot_history_change();

-- At commit: the lots of a movement add up to it, untracked products have none, and nothing expired was shipped.
CREATE FUNCTION inventory.check_movement_lots() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    m    inventory.stock_movements;
    kind text;
    named numeric;
BEGIN
    SELECT * INTO m FROM inventory.stock_movements
     WHERE tenant_id = NEW.tenant_id AND id = COALESCE(to_jsonb(NEW) ->> 'movement_id', to_jsonb(NEW) ->> 'id')::uuid;
    SELECT tracking INTO kind FROM inventory.products WHERE tenant_id = m.tenant_id AND id = m.product_id;
    SELECT sum(x.quantity) INTO named FROM inventory.stock_movement_lots x WHERE x.tenant_id = m.tenant_id AND x.movement_id = m.id;
    IF named IS DISTINCT FROM (CASE WHEN kind = 'NONE' THEN NULL ELSE m.quantity END) THEN
        RAISE EXCEPTION 'the batches or serial numbers of a movement must add up to it' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF m.source_type = 'SHIPMENT' AND kind = 'BATCH' AND EXISTS (
        SELECT 1 FROM inventory.stock_movement_lots x JOIN inventory.lots t ON t.tenant_id = x.tenant_id AND t.id = x.lot_id
         WHERE x.tenant_id = m.tenant_id AND x.movement_id = m.id AND t.expires_on < inventory.local_date(m.company_id, m.occurred_at)) THEN
        RAISE EXCEPTION 'expired stock cannot be shipped' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_movements_lots AFTER INSERT ON inventory.stock_movements
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory.check_movement_lots();
CREATE CONSTRAINT TRIGGER stock_movement_lots_total AFTER INSERT ON inventory.stock_movement_lots
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory.check_movement_lots();

-- At commit: the lots in a warehouse add up to what is on hand there. Serial numbers are only checked along with the
-- balance, not one by one: a delivery of hundreds would otherwise be added up hundreds of times.
CREATE FUNCTION inventory.check_lot_balances() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    b jsonb := CASE WHEN TG_OP = 'DELETE' THEN to_jsonb(OLD) ELSE to_jsonb(NEW) END;
BEGIN
    IF EXISTS (
        SELECT 1 FROM inventory.stock_balances s
          JOIN inventory.products p ON p.tenant_id = s.tenant_id AND p.id = s.product_id AND p.tracking <> 'NONE'
         WHERE s.tenant_id = (b ->> 'tenant_id')::uuid AND s.company_id = (b ->> 'company_id')::uuid
           AND s.product_id = (b ->> 'product_id')::uuid AND s.warehouse_id = (b ->> 'warehouse_id')::uuid
           AND s.on_hand <> (SELECT COALESCE(sum(l.on_hand), 0) FROM inventory.stock_lot_balances l
                              WHERE l.tenant_id = s.tenant_id AND l.company_id = s.company_id
                                AND l.product_id = s.product_id AND l.warehouse_id = s.warehouse_id)) THEN
        RAISE EXCEPTION 'batches and serial numbers do not match the stock on hand' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_balances_match_lots AFTER INSERT OR UPDATE OF on_hand ON inventory.stock_balances
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory.check_lot_balances();
CREATE CONSTRAINT TRIGGER stock_lot_balances_match AFTER INSERT OR UPDATE ON inventory.stock_lot_balances
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.tracking = 'BATCH') EXECUTE FUNCTION inventory.check_lot_balances();
CREATE CONSTRAINT TRIGGER stock_lot_balances_match_delete AFTER DELETE ON inventory.stock_lot_balances
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (OLD.tracking = 'BATCH') EXECUTE FUNCTION inventory.check_lot_balances();

REVOKE DELETE ON inventory.lots FROM stanford_app;
REVOKE UPDATE, DELETE ON inventory.stock_movement_lots FROM stanford_app;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['lots','stock_movement_lots','stock_lot_balances'] LOOP
        EXECUTE format('ALTER TABLE inventory.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE inventory.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY %I ON inventory.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
            t || '_tenant', t);
    END LOOP;
END $$;
