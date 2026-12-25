-- ============ What stock is worth: moving average cost per product and company ============
-- A second append-only ledger beside the quantity ledger. Every movement that changes what the company owns has one
-- entry here with the value it added or removed; transfers between warehouses have none. Values are in the company's
-- base currency, rounded to its own decimals, so the running value is an exact sum. See ADR-0006.
ALTER TABLE inventory.stock_movements
    ADD CONSTRAINT stock_movements_product_id_uq UNIQUE (tenant_id, company_id, product_id, id);

-- The running totals, and the row every costed posting of a product locks.
CREATE TABLE inventory.stock_values (
    tenant_id     UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id    UUID          NOT NULL,
    product_id    UUID          NOT NULL,
    quantity      NUMERIC(20,6) NOT NULL DEFAULT 0,
    value         NUMERIC(28,6) NOT NULL DEFAULT 0,
    unit_cost     NUMERIC(28,10),                       -- the average; the last one known when nothing is on hand
    last_entry_no BIGINT        NOT NULL DEFAULT 0,
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, company_id, product_id),
    CONSTRAINT stock_values_quantity_non_negative CHECK (quantity >= 0),
    CONSTRAINT stock_values_value_non_negative CHECK (value >= 0),
    CONSTRAINT stock_values_nothing_is_worth_nothing CHECK (quantity > 0 OR value = 0),
    CONSTRAINT stock_values_unit_cost_non_negative CHECK (unit_cost >= 0),
    FOREIGN KEY (tenant_id, company_id, product_id) REFERENCES inventory.products (tenant_id, company_id, id)
);

CREATE TABLE inventory.stock_value_entries (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id     UUID          NOT NULL,
    product_id     UUID          NOT NULL,
    entry_no       BIGINT        NOT NULL,              -- 1, 2, 3 ... per product: the order in which costs were worked out
    kind           TEXT          NOT NULL,
    movement_id    UUID,
    quantity       NUMERIC(20,6) NOT NULL,
    value          NUMERIC(28,6) NOT NULL,
    quantity_after NUMERIC(20,6) NOT NULL,
    value_after    NUMERIC(28,6) NOT NULL,
    note           TEXT,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by     UUID REFERENCES identity.users(id),
    CONSTRAINT stock_value_entries_kind_valid CHECK (kind IN ('OPENING','MOVEMENT','REVALUATION')),
    CONSTRAINT stock_value_entries_shape CHECK (
        (kind = 'MOVEMENT' AND movement_id IS NOT NULL AND quantity <> 0 AND sign(value) IN (0, sign(quantity)))
        OR (kind = 'REVALUATION' AND movement_id IS NULL AND quantity = 0 AND value <> 0 AND note IS NOT NULL)
        OR (kind = 'OPENING' AND movement_id IS NULL AND entry_no = 1 AND quantity > 0 AND value >= 0)),
    CONSTRAINT stock_value_entries_author CHECK (created_by IS NOT NULL OR kind = 'OPENING'),
    CONSTRAINT stock_value_entries_after_valid CHECK (
        quantity_after >= 0 AND value_after >= 0 AND (quantity_after > 0 OR value_after = 0)),
    CONSTRAINT stock_value_entries_order_uq UNIQUE (tenant_id, company_id, product_id, entry_no),
    CONSTRAINT stock_value_entries_movement_uq UNIQUE (movement_id),
    FOREIGN KEY (tenant_id, company_id, product_id) REFERENCES inventory.stock_values (tenant_id, company_id, product_id),
    FOREIGN KEY (tenant_id, company_id, product_id, movement_id)
        REFERENCES inventory.stock_movements (tenant_id, company_id, product_id, id)
);

-- ============ Opening values for stock that is already here ============
-- One entry per product: what is on hand, at the average cost of its costed receipts less what was taken back.
-- Stock received without a cost opens at zero with an unknown cost, and is given one by a revaluation.
-- The owner is subject to forced row security, so it is lifted for this statement and put back in the same transaction.
ALTER TABLE inventory.stock_movements NO FORCE ROW LEVEL SECURITY;
ALTER TABLE inventory.stock_balances  NO FORCE ROW LEVEL SECURITY;
ALTER TABLE organization.companies    NO FORCE ROW LEVEL SECURITY;

CREATE TEMP TABLE opening ON COMMIT DROP AS
SELECT b.tenant_id, b.company_id, b.product_id, b.quantity, c.unit_cost::numeric(28,10) AS unit_cost,
       round(b.quantity * COALESCE(c.unit_cost, 0),
             CASE WHEN co.base_currency IN ('ADP','BEF','BIF','BYB','BYR','CLP','DJF','ESP','GNF','GRD','ISK','ITL','JPY','KMF','KRW',
                                            'LUF','MGF','PTE','PYG','ROL','RWF','TPE','TRL','UGX','UYI','VND','VUV','XAF','XOF','XPF') THEN 0
                  WHEN co.base_currency IN ('BHD','IQD','JOD','KWD','LYD','OMR','TND') THEN 3
                  WHEN co.base_currency = 'CLF' THEN 4
                  ELSE 2 END) AS value
  FROM (SELECT tenant_id, company_id, product_id, sum(on_hand) AS quantity
          FROM inventory.stock_balances GROUP BY 1, 2, 3) b
  JOIN organization.companies co ON co.id = b.company_id AND co.tenant_id = b.tenant_id
  LEFT JOIN LATERAL (
        SELECT CASE WHEN sum(m.quantity) > 0 AND sum(m.quantity * m.unit_cost) >= 0
                    THEN sum(m.quantity * m.unit_cost) / sum(m.quantity)
                    ELSE sum(m.quantity * m.unit_cost) FILTER (WHERE m.quantity > 0)
                         / sum(m.quantity) FILTER (WHERE m.quantity > 0) END AS unit_cost
          FROM inventory.stock_movements m
         WHERE m.tenant_id = b.tenant_id AND m.company_id = b.company_id AND m.product_id = b.product_id
           AND m.unit_cost IS NOT NULL) c ON true;

INSERT INTO inventory.stock_values (tenant_id, company_id, product_id, quantity, value, unit_cost, last_entry_no)
SELECT tenant_id, company_id, product_id, quantity, value,
       CASE WHEN quantity > 0 AND unit_cost IS NOT NULL THEN value / quantity ELSE unit_cost END,   -- after rounding, as always
       CASE WHEN quantity > 0 THEN 1 ELSE 0 END
  FROM opening;

INSERT INTO inventory.stock_value_entries
    (tenant_id, company_id, product_id, entry_no, kind, quantity, value, quantity_after, value_after, note)
SELECT tenant_id, company_id, product_id, 1, 'OPENING', quantity, value, quantity, value,
       CASE WHEN unit_cost IS NULL THEN 'On hand when valuation began. Its cost was never recorded.'
            ELSE 'On hand when valuation began, at the average cost of its receipts.' END
  FROM opening WHERE quantity > 0;

ALTER TABLE inventory.stock_movements FORCE ROW LEVEL SECURITY;
ALTER TABLE inventory.stock_balances  FORCE ROW LEVEL SECURITY;
ALTER TABLE organization.companies    FORCE ROW LEVEL SECURITY;

-- ============ Guards ============
-- Each entry continues from the one before it, so the chain proves every total without adding it all up again.
CREATE FUNCTION inventory.guard_value_entry() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    prior_quantity NUMERIC := 0;
    prior_value    NUMERIC := 0;
BEGIN
    IF NEW.entry_no > 1 THEN
        SELECT quantity_after, value_after INTO prior_quantity, prior_value FROM inventory.stock_value_entries
         WHERE tenant_id = NEW.tenant_id AND company_id = NEW.company_id AND product_id = NEW.product_id
           AND entry_no = NEW.entry_no - 1;
    END IF;
    IF NEW.entry_no < 1 OR prior_quantity IS NULL
       OR NEW.quantity_after <> prior_quantity + NEW.quantity OR NEW.value_after <> prior_value + NEW.value THEN
        RAISE EXCEPTION 'a stock value entry must continue from the one before it' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.kind = 'OPENING' THEN
        RAISE EXCEPTION 'opening values are only made when valuation begins' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.kind = 'MOVEMENT' AND NOT EXISTS (
        SELECT 1 FROM inventory.stock_movements m
         WHERE m.tenant_id = NEW.tenant_id AND m.id = NEW.movement_id AND m.quantity = NEW.quantity AND m.transfer_id IS NULL) THEN
        RAISE EXCEPTION 'a stock value entry must match its movement' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER stock_value_entries_guard BEFORE INSERT ON inventory.stock_value_entries
    FOR EACH ROW EXECUTE FUNCTION inventory.guard_value_entry();

CREATE FUNCTION inventory.reject_value_change() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    RAISE EXCEPTION 'stock_value_entries is append-only: % is not allowed', TG_OP USING ERRCODE = 'integrity_constraint_violation';
END $$;
CREATE TRIGGER stock_value_entries_immutable BEFORE UPDATE OR DELETE ON inventory.stock_value_entries
    FOR EACH ROW EXECUTE FUNCTION inventory.reject_value_change();
CREATE TRIGGER stock_value_entries_no_truncate BEFORE TRUNCATE ON inventory.stock_value_entries
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.reject_value_change();

-- No stock can come or go without a value. Checked at commit, when both ledgers are written.
CREATE FUNCTION inventory.check_movement_valued() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM inventory.stock_value_entries e WHERE e.movement_id = NEW.id) THEN
        RAISE EXCEPTION 'a stock movement needs a value' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_movements_valued AFTER INSERT ON inventory.stock_movements
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.transfer_id IS NULL) EXECUTE FUNCTION inventory.check_movement_valued();

-- The running totals are those of the last entry.
CREATE FUNCTION inventory.check_stock_value() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    IF EXISTS (
        SELECT 1 FROM inventory.stock_values v
          LEFT JOIN LATERAL (
                SELECT e.entry_no, e.quantity_after, e.value_after FROM inventory.stock_value_entries e
                 WHERE e.tenant_id = v.tenant_id AND e.company_id = v.company_id AND e.product_id = v.product_id
                 ORDER BY e.entry_no DESC LIMIT 1) l ON true
         WHERE v.tenant_id = NEW.tenant_id AND v.company_id = NEW.company_id AND v.product_id = NEW.product_id
           AND (v.last_entry_no, v.quantity, v.value)
               IS DISTINCT FROM (COALESCE(l.entry_no, 0), COALESCE(l.quantity_after, 0), COALESCE(l.value_after, 0))) THEN
        RAISE EXCEPTION 'stock value does not match its entries' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_values_match AFTER INSERT OR UPDATE ON inventory.stock_values
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory.check_stock_value();
CREATE CONSTRAINT TRIGGER stock_value_entries_match AFTER INSERT ON inventory.stock_value_entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory.check_stock_value();

REVOKE DELETE ON inventory.stock_values FROM stanford_app;
REVOKE UPDATE, DELETE ON inventory.stock_value_entries FROM stanford_app;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['stock_values','stock_value_entries'] LOOP
        EXECUTE format('ALTER TABLE inventory.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE inventory.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY %I ON inventory.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
            t || '_tenant', t);
    END LOOP;
END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
    ('inventory.cost.read',   'inventory', 'View what stock cost and what it is worth'),
    ('inventory.cost.adjust', 'inventory', 'Change the cost of stock on hand');
