-- Composite keys so a movement's product and warehouse are provably in the SAME company.
ALTER TABLE organization.warehouses ADD CONSTRAINT warehouses_tenant_company_id_uq UNIQUE (tenant_id, company_id, id);
ALTER TABLE inventory.products      ADD CONSTRAINT products_tenant_company_id_uq   UNIQUE (tenant_id, company_id, id);

-- The ledger: the authoritative, immutable history of stock. Quantities are in the product's base unit.
-- quantity is SIGNED: positive adds stock, negative removes it.
CREATE TABLE inventory.stock_movements (
                                           id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                           tenant_id       UUID          NOT NULL REFERENCES platform.tenants(id),
                                           company_id      UUID          NOT NULL,
                                           product_id      UUID          NOT NULL,
                                           warehouse_id    UUID          NOT NULL,
                                           movement_type   TEXT          NOT NULL,
                                           quantity        NUMERIC(20,6) NOT NULL,
                                           transfer_id     UUID,                     -- links the two legs of a transfer
                                           note            TEXT,
                                           idempotency_key TEXT,                     -- retry-safe posting
                                           occurred_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
                                           created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
                                           created_by      UUID          NOT NULL REFERENCES identity.users(id),
                                           request_id      TEXT,
                                           CONSTRAINT stock_movements_type_valid CHECK (movement_type IN ('RECEIPT','ISSUE','ADJUSTMENT','TRANSFER_OUT','TRANSFER_IN')),
                                           CONSTRAINT stock_movements_quantity_nonzero CHECK (quantity <> 0),
                                           CONSTRAINT stock_movements_sign_matches_type CHECK (
                                               (movement_type IN ('RECEIPT','TRANSFER_IN') AND quantity > 0)
                                                   OR (movement_type IN ('ISSUE','TRANSFER_OUT') AND quantity < 0)
                                                   OR movement_type = 'ADJUSTMENT'),
                                           CONSTRAINT stock_movements_transfer_link CHECK ((movement_type LIKE 'TRANSFER_%') = (transfer_id IS NOT NULL)),
                                           FOREIGN KEY (tenant_id, company_id, product_id)   REFERENCES inventory.products (tenant_id, company_id, id),
                                           FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id)
);
CREATE INDEX stock_movements_product_idx   ON inventory.stock_movements (tenant_id, company_id, product_id, created_at DESC);
CREATE INDEX stock_movements_warehouse_idx ON inventory.stock_movements (tenant_id, company_id, warehouse_id, created_at DESC);
CREATE INDEX stock_movements_time_idx      ON inventory.stock_movements (tenant_id, company_id, created_at DESC, id DESC);
CREATE UNIQUE INDEX stock_movements_idempotency_uq ON inventory.stock_movements (tenant_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- Append-only, three layers deep: no privilege to change it, no policy that would allow it,
-- and a trigger that refuses even the table owner.
REVOKE UPDATE, DELETE ON inventory.stock_movements FROM stanford_app;
CREATE FUNCTION inventory.reject_ledger_change() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    RAISE EXCEPTION 'stock_movements is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'integrity_constraint_violation';
END $$;
CREATE TRIGGER stock_movements_immutable BEFORE UPDATE OR DELETE ON inventory.stock_movements
    FOR EACH ROW EXECUTE FUNCTION inventory.reject_ledger_change();
CREATE TRIGGER stock_movements_no_truncate BEFORE TRUNCATE ON inventory.stock_movements
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.reject_ledger_change();

-- The snapshot: how much is on hand right now, kept in step with the ledger in the same transaction.
-- It can be rebuilt from the ledger at any time (see the reconciliation check).
CREATE TABLE inventory.stock_balances (
                                          tenant_id    UUID          NOT NULL REFERENCES platform.tenants(id),
                                          company_id   UUID          NOT NULL,
                                          product_id   UUID          NOT NULL,
                                          warehouse_id UUID          NOT NULL,
                                          on_hand      NUMERIC(20,6) NOT NULL,
                                          updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
                                          version      BIGINT        NOT NULL DEFAULT 0,
                                          PRIMARY KEY (tenant_id, company_id, product_id, warehouse_id),
    -- The negative-stock policy, enforced by the database itself: stock can never go below zero.
                                          CONSTRAINT stock_balances_non_negative CHECK (on_hand >= 0),
                                          FOREIGN KEY (tenant_id, company_id, product_id)   REFERENCES inventory.products (tenant_id, company_id, id),
                                          FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id)
);
REVOKE DELETE ON inventory.stock_balances FROM stanford_app;

DO $$
    DECLARE t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY['stock_movements','stock_balances'] LOOP
                EXECUTE format('ALTER TABLE inventory.%I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('ALTER TABLE inventory.%I FORCE ROW LEVEL SECURITY', t);
                EXECUTE format(
                        'CREATE POLICY %I ON inventory.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
                        t || '_tenant', t);
            END LOOP;
    END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
                                                                 ('inventory.stock.read',   'inventory', 'View stock levels and movements'),
                                                                 ('inventory.stock.post',   'inventory', 'Receive, issue and transfer stock'),
                                                                 ('inventory.stock.adjust', 'inventory', 'Adjust stock quantities (stocktake corrections)');