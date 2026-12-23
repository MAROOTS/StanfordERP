-- ============ Document numbers become shared: sales documents are numbered by the same counter ============
ALTER TABLE procurement.document_numbers SET SCHEMA platform;
ALTER TABLE platform.document_numbers
    DROP CONSTRAINT document_numbers_type_valid,
    ADD CONSTRAINT document_numbers_type_valid CHECK (document_type IN ('PO','GRN','GRC','RTS','QT','SO','SHP'));

-- ============ Reservations: stock promised to a document, still in the warehouse ============
-- Available to promise = on_hand - reserved. Reserved stock cannot be issued, transferred, returned or adjusted away:
-- every such movement lowers on_hand and would break the second constraint.
ALTER TABLE inventory.stock_balances
    ADD COLUMN reserved NUMERIC(20,6) NOT NULL DEFAULT 0,
    ADD CONSTRAINT stock_balances_reserved_non_negative CHECK (reserved >= 0),
    ADD CONSTRAINT stock_balances_reserved_covered CHECK (reserved <= on_hand);

CREATE TABLE inventory.stock_reservations (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id     UUID          NOT NULL,
    product_id     UUID          NOT NULL,
    warehouse_id   UUID          NOT NULL,
    source_type    TEXT          NOT NULL,
    source_id      UUID          NOT NULL,
    source_line_id UUID          NOT NULL,
    quantity       NUMERIC(20,6) NOT NULL,            -- what is still held; the row goes when nothing is
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT stock_reservations_source_valid CHECK (source_type IN ('SALES_ORDER')),
    CONSTRAINT stock_reservations_quantity_positive CHECK (quantity > 0),
    CONSTRAINT stock_reservations_line_uq UNIQUE (tenant_id, source_type, source_line_id),
    FOREIGN KEY (tenant_id, company_id, product_id, warehouse_id)
        REFERENCES inventory.stock_balances (tenant_id, company_id, product_id, warehouse_id)
);
CREATE INDEX stock_reservations_source_idx ON inventory.stock_reservations (tenant_id, source_type, source_id);
CREATE INDEX stock_reservations_balance_idx ON inventory.stock_reservations (tenant_id, company_id, product_id, warehouse_id);

-- The reserved total must equal the reservations behind it. Checked at commit, when every row is in place.
CREATE FUNCTION inventory.check_reserved_total() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    b jsonb := CASE WHEN TG_OP = 'DELETE' THEN to_jsonb(OLD) ELSE to_jsonb(NEW) END;
BEGIN
    IF EXISTS (
        SELECT 1 FROM inventory.stock_balances s
         WHERE s.tenant_id = (b ->> 'tenant_id')::uuid AND s.company_id = (b ->> 'company_id')::uuid
           AND s.product_id = (b ->> 'product_id')::uuid AND s.warehouse_id = (b ->> 'warehouse_id')::uuid
           AND s.reserved <> (SELECT COALESCE(sum(r.quantity), 0) FROM inventory.stock_reservations r
                               WHERE r.tenant_id = s.tenant_id AND r.company_id = s.company_id
                                 AND r.product_id = s.product_id AND r.warehouse_id = s.warehouse_id)) THEN
        RAISE EXCEPTION 'reserved stock does not match the reservations' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_balances_reserved_total AFTER INSERT OR UPDATE OF reserved ON inventory.stock_balances
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory.check_reserved_total();
CREATE CONSTRAINT TRIGGER stock_reservations_total AFTER INSERT OR UPDATE OR DELETE ON inventory.stock_reservations
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory.check_reserved_total();

ALTER TABLE inventory.stock_movements
    DROP CONSTRAINT stock_movements_source_type_valid,
    ADD CONSTRAINT stock_movements_source_type_valid CHECK (
        source_type IN ('GOODS_RECEIPT','RECEIPT_CORRECTION','SUPPLIER_RETURN','SHIPMENT'));

-- ============ Sales ============
CREATE SCHEMA IF NOT EXISTS sales;
GRANT USAGE ON SCHEMA sales TO stanford_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA sales
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stanford_app;

CREATE TABLE sales.price_lists (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id UUID        NOT NULL,
    code       TEXT        NOT NULL,
    name       TEXT        NOT NULL,
    currency   CHAR(3)     NOT NULL,
    status     TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID        NOT NULL REFERENCES identity.users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID        NOT NULL REFERENCES identity.users(id),
    version    BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT price_lists_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
    CONSTRAINT price_lists_currency_valid CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT price_lists_code_uq UNIQUE (tenant_id, company_id, code),
    CONSTRAINT price_lists_company_id_uq UNIQUE (tenant_id, company_id, id),
    CONSTRAINT price_lists_currency_uq UNIQUE (tenant_id, company_id, id, currency),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);

CREATE TABLE sales.price_list_items (
    tenant_id     UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id    UUID          NOT NULL,
    price_list_id UUID          NOT NULL,
    product_id    UUID          NOT NULL,
    unit_price    NUMERIC(20,6) NOT NULL,             -- the list's currency, per base unit, excluding tax
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by    UUID          NOT NULL REFERENCES identity.users(id),
    PRIMARY KEY (tenant_id, price_list_id, product_id),
    CONSTRAINT price_list_items_price_valid CHECK (unit_price >= 0),
    FOREIGN KEY (tenant_id, company_id, price_list_id) REFERENCES sales.price_lists (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, product_id) REFERENCES inventory.products (tenant_id, company_id, id)
);

CREATE TABLE sales.customers (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id          UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id         UUID        NOT NULL,
    code               TEXT        NOT NULL,
    name               TEXT        NOT NULL,
    email              TEXT,
    phone              TEXT,
    tax_pin            TEXT,
    billing_address    TEXT,
    delivery_address   TEXT,
    payment_terms_days INT         NOT NULL DEFAULT 0,
    currency           CHAR(3)     NOT NULL,
    price_list_id      UUID,
    status             TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by         UUID        NOT NULL REFERENCES identity.users(id),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by         UUID        NOT NULL REFERENCES identity.users(id),
    version            BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT customers_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
    CONSTRAINT customers_terms_valid CHECK (payment_terms_days BETWEEN 0 AND 365),
    CONSTRAINT customers_currency_valid CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT customers_code_uq UNIQUE (tenant_id, company_id, code),
    CONSTRAINT customers_company_id_uq UNIQUE (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id),
    -- currency is part of the key: a customer can only have a price list in their own currency
    FOREIGN KEY (tenant_id, company_id, price_list_id, currency)
        REFERENCES sales.price_lists (tenant_id, company_id, id, currency)
);
CREATE INDEX customers_company_name_idx ON sales.customers (tenant_id, company_id, lower(name));

CREATE TABLE sales.sales_orders (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id          UUID           NOT NULL REFERENCES platform.tenants(id),
    company_id         UUID           NOT NULL,
    number             TEXT           NOT NULL,
    customer_id        UUID           NOT NULL,
    warehouse_id       UUID           NOT NULL,       -- where it is reserved and shipped from
    currency           CHAR(3)        NOT NULL,
    exchange_rate      NUMERIC(20,10) NOT NULL,       -- base currency units per 1 unit of the order currency
    order_date         DATE           NOT NULL,
    requested_date     DATE,
    customer_reference TEXT,
    delivery_address   TEXT,
    note               TEXT,
    status             TEXT           NOT NULL DEFAULT 'DRAFT',
    quote_number       TEXT,                          -- of the quotation now in force, if it was quoted
    valid_until        DATE,
    confirmed_by       UUID           REFERENCES identity.users(id),
    confirmed_at       TIMESTAMPTZ,
    end_reason         TEXT,
    idempotency_key    TEXT           NOT NULL,
    request_hash       TEXT           NOT NULL,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by         UUID           NOT NULL REFERENCES identity.users(id),
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_by         UUID           NOT NULL REFERENCES identity.users(id),
    version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT sales_orders_status_valid CHECK (
        status IN ('DRAFT','QUOTED','CONFIRMED','PARTIALLY_SHIPPED','SHIPPED','CLOSED','CANCELLED')),
    CONSTRAINT sales_orders_currency_valid CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT sales_orders_rate_positive CHECK (exchange_rate > 0),
    CONSTRAINT sales_orders_dates_valid CHECK (requested_date IS NULL OR requested_date >= order_date),
    CONSTRAINT sales_orders_quote_complete CHECK (
        (quote_number IS NULL) = (valid_until IS NULL) AND (status <> 'QUOTED' OR quote_number IS NOT NULL)),
    CONSTRAINT sales_orders_confirmation_complete CHECK ((confirmed_by IS NULL) = (confirmed_at IS NULL)),
    CONSTRAINT sales_orders_confirmation_matches_status CHECK (
        CASE WHEN status IN ('DRAFT','QUOTED') THEN confirmed_by IS NULL
             WHEN status = 'CANCELLED' THEN true
             ELSE confirmed_by IS NOT NULL END),
    CONSTRAINT sales_orders_company_id_uq UNIQUE (tenant_id, company_id, id),
    CONSTRAINT sales_orders_number_uq UNIQUE (tenant_id, company_id, number),
    CONSTRAINT sales_orders_quote_number_uq UNIQUE (tenant_id, company_id, quote_number),
    CONSTRAINT sales_orders_idempotency_uq UNIQUE (tenant_id, idempotency_key),
    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id),
    FOREIGN KEY (tenant_id, company_id, customer_id) REFERENCES sales.customers (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id)
);
CREATE INDEX sales_orders_time_idx ON sales.sales_orders (tenant_id, company_id, created_at DESC, id DESC);
CREATE INDEX sales_orders_customer_idx ON sales.sales_orders (tenant_id, company_id, customer_id);

CREATE TABLE sales.sales_order_lines (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id       UUID          NOT NULL,
    order_id         UUID          NOT NULL,
    line_no          INT           NOT NULL,
    product_id       UUID          NOT NULL,
    description      TEXT,
    quantity         NUMERIC(20,6) NOT NULL,
    unit_price       NUMERIC(20,6) NOT NULL,          -- order currency, excluding tax
    tax_percent      NUMERIC(7,4)  NOT NULL DEFAULT 0,
    net_amount       NUMERIC(30,6) NOT NULL,
    tax_amount       NUMERIC(30,6) NOT NULL,
    shipped_quantity NUMERIC(20,6) NOT NULL DEFAULT 0,
    CONSTRAINT sales_order_lines_no_positive CHECK (line_no > 0),
    CONSTRAINT sales_order_lines_quantity_positive CHECK (quantity > 0),
    CONSTRAINT sales_order_lines_amounts_valid CHECK (unit_price >= 0 AND net_amount >= 0 AND tax_amount >= 0),
    CONSTRAINT sales_order_lines_tax_valid CHECK (tax_percent BETWEEN 0 AND 100),
    CONSTRAINT sales_order_lines_not_over_shipped CHECK (shipped_quantity >= 0 AND shipped_quantity <= quantity),
    CONSTRAINT sales_order_lines_no_uq UNIQUE (tenant_id, order_id, line_no),
    CONSTRAINT sales_order_lines_order_id_uq UNIQUE (tenant_id, company_id, order_id, id),
    FOREIGN KEY (tenant_id, company_id, order_id) REFERENCES sales.sales_orders (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, product_id) REFERENCES inventory.products (tenant_id, company_id, id)
);

CREATE TABLE sales.shipments (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID        NOT NULL REFERENCES platform.tenants(id),
    company_id      UUID        NOT NULL,
    number          TEXT        NOT NULL,
    order_id        UUID        NOT NULL,
    warehouse_id    UUID        NOT NULL,
    shipped_at      TIMESTAMPTZ NOT NULL,
    carrier         TEXT,
    tracking_number TEXT,
    note            TEXT,
    idempotency_key TEXT        NOT NULL,
    request_hash    TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      UUID        NOT NULL REFERENCES identity.users(id),
    CONSTRAINT shipments_number_uq UNIQUE (tenant_id, company_id, number),
    CONSTRAINT shipments_idempotency_uq UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT shipments_order_id_uq UNIQUE (tenant_id, company_id, order_id, id),
    FOREIGN KEY (tenant_id, company_id, order_id) REFERENCES sales.sales_orders (tenant_id, company_id, id),
    FOREIGN KEY (tenant_id, company_id, warehouse_id) REFERENCES organization.warehouses (tenant_id, company_id, id)
);

CREATE TABLE sales.shipment_lines (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID          NOT NULL REFERENCES platform.tenants(id),
    company_id    UUID          NOT NULL,
    order_id      UUID          NOT NULL,
    shipment_id   UUID          NOT NULL,
    order_line_id UUID          NOT NULL,
    quantity      NUMERIC(20,6) NOT NULL,
    CONSTRAINT shipment_lines_quantity_positive CHECK (quantity > 0),
    CONSTRAINT shipment_lines_once_uq UNIQUE (tenant_id, shipment_id, order_line_id),
    FOREIGN KEY (tenant_id, company_id, order_id, shipment_id) REFERENCES sales.shipments (tenant_id, company_id, order_id, id),
    FOREIGN KEY (tenant_id, company_id, order_id, order_line_id)
        REFERENCES sales.sales_order_lines (tenant_id, company_id, order_id, id)
);
CREATE INDEX shipment_lines_order_line_idx ON sales.shipment_lines (tenant_id, order_line_id);

-- ============ Guards ============
CREATE FUNCTION sales.reject_change() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN
    RAISE EXCEPTION '% does not allow %', TG_TABLE_NAME, TG_OP USING ERRCODE = 'integrity_constraint_violation';
END $$;

CREATE FUNCTION sales.guard_order() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    lifecycle CONSTANT text[] := ARRAY['status','quote_number','valid_until','confirmed_by','confirmed_at','end_reason',
                                       'updated_at','updated_by','version'];
    fixed     CONSTANT text[] := ARRAY['id','tenant_id','company_id','number','idempotency_key','request_hash',
                                       'created_at','created_by'];
    k text;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' THEN
            RAISE EXCEPTION 'sales orders start as DRAFT' USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        RETURN NEW;
    END IF;
    FOREACH k IN ARRAY fixed LOOP
        IF to_jsonb(NEW) -> k IS DISTINCT FROM to_jsonb(OLD) -> k THEN
            RAISE EXCEPTION 'sales order % cannot change', k USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END LOOP;
    IF OLD.status <> 'DRAFT' AND (to_jsonb(NEW) - lifecycle) IS DISTINCT FROM (to_jsonb(OLD) - lifecycle) THEN
        RAISE EXCEPTION 'a quoted or confirmed sales order is frozen' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.confirmed_by IS NOT NULL
        AND (NEW.confirmed_by, NEW.confirmed_at, NEW.quote_number, NEW.valid_until)
            IS DISTINCT FROM (OLD.confirmed_by, OLD.confirmed_at, OLD.quote_number, OLD.valid_until) THEN
        RAISE EXCEPTION 'a confirmation cannot be rewritten' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (NEW.status = OLD.status AND OLD.status IN ('SHIPPED','CLOSED','CANCELLED'))
        OR (NEW.status <> OLD.status AND (OLD.status, NEW.status) NOT IN (
            ('DRAFT','QUOTED'), ('DRAFT','CONFIRMED'), ('DRAFT','CANCELLED'),
            ('QUOTED','DRAFT'), ('QUOTED','CONFIRMED'), ('QUOTED','CANCELLED'),
            ('CONFIRMED','CANCELLED'), ('CONFIRMED','PARTIALLY_SHIPPED'), ('CONFIRMED','SHIPPED'),
            ('PARTIALLY_SHIPPED','SHIPPED'), ('PARTIALLY_SHIPPED','CLOSED'))) THEN
        RAISE EXCEPTION 'sales order cannot go from % to %', OLD.status, NEW.status
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER sales_orders_guard BEFORE INSERT OR UPDATE ON sales.sales_orders
    FOR EACH ROW EXECUTE FUNCTION sales.guard_order();
CREATE TRIGGER sales_orders_no_delete BEFORE DELETE ON sales.sales_orders
    FOR EACH ROW EXECUTE FUNCTION sales.reject_change();

CREATE FUNCTION sales.guard_order_line() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    line         sales.sales_order_lines;
    order_status text;
BEGIN
    line := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
    IF TG_OP = 'UPDATE' AND NEW.order_id <> OLD.order_id THEN
        RAISE EXCEPTION 'a line cannot move to another order' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    SELECT status INTO order_status FROM sales.sales_orders WHERE tenant_id = line.tenant_id AND id = line.order_id;
    IF order_status = 'DRAFT' AND (TG_OP = 'DELETE' OR NEW.shipped_quantity = 0) THEN
        RETURN line;
    END IF;
    IF TG_OP = 'UPDATE' AND order_status IN ('CONFIRMED','PARTIALLY_SHIPPED')
        AND NEW.shipped_quantity >= OLD.shipped_quantity
        AND (to_jsonb(NEW) - 'shipped_quantity') = (to_jsonb(OLD) - 'shipped_quantity') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'the lines of this sales order are frozen' USING ERRCODE = 'integrity_constraint_violation';
END $$;
CREATE TRIGGER sales_order_lines_guard BEFORE INSERT OR UPDATE OR DELETE ON sales.sales_order_lines
    FOR EACH ROW EXECUTE FUNCTION sales.guard_order_line();

CREATE TRIGGER shipments_immutable BEFORE UPDATE OR DELETE ON sales.shipments
    FOR EACH ROW EXECUTE FUNCTION sales.reject_change();
CREATE TRIGGER shipments_no_truncate BEFORE TRUNCATE ON sales.shipments
    FOR EACH STATEMENT EXECUTE FUNCTION sales.reject_change();
CREATE TRIGGER shipment_lines_immutable BEFORE UPDATE OR DELETE ON sales.shipment_lines
    FOR EACH ROW EXECUTE FUNCTION sales.reject_change();
CREATE TRIGGER shipment_lines_no_truncate BEFORE TRUNCATE ON sales.shipment_lines
    FOR EACH STATEMENT EXECUTE FUNCTION sales.reject_change();

-- shipped_quantity must equal the shipments behind it. Checked at commit.
CREATE FUNCTION sales.check_shipped_total() RETURNS trigger LANGUAGE plpgsql AS
$$
DECLARE
    line_id UUID := COALESCE((to_jsonb(NEW) ->> 'order_line_id')::uuid, NEW.id);
BEGIN
    IF EXISTS (
        SELECT 1 FROM sales.sales_order_lines l
         WHERE l.tenant_id = NEW.tenant_id AND l.id = line_id
           AND l.shipped_quantity <> (SELECT COALESCE(sum(s.quantity), 0) FROM sales.shipment_lines s
                                       WHERE s.tenant_id = l.tenant_id AND s.order_line_id = l.id)) THEN
        RAISE EXCEPTION 'shipped quantities do not match the shipments' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER sales_order_lines_total AFTER UPDATE OF shipped_quantity ON sales.sales_order_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION sales.check_shipped_total();
CREATE CONSTRAINT TRIGGER shipment_lines_total AFTER INSERT ON sales.shipment_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION sales.check_shipped_total();

REVOKE DELETE ON sales.customers, sales.price_lists, sales.sales_orders FROM stanford_app;
REVOKE UPDATE, DELETE ON sales.shipments, sales.shipment_lines FROM stanford_app;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['inventory.stock_reservations','sales.price_lists','sales.price_list_items','sales.customers',
                             'sales.sales_orders','sales.sales_order_lines','sales.shipments','sales.shipment_lines'] LOOP
        EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY %I ON %s USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
            split_part(t, '.', 2) || '_tenant', t);
    END LOOP;
END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
    ('sales.customer.read',   'sales', 'View customers'),
    ('sales.customer.manage', 'sales', 'Create and edit customers'),
    ('sales.price.read',      'sales', 'View price lists'),
    ('sales.price.manage',    'sales', 'Create price lists and change prices'),
    ('sales.order.read',      'sales', 'View quotations, sales orders and shipments'),
    ('sales.order.manage',    'sales', 'Quote, confirm, cancel and close sales orders, and reserve stock for them'),
    ('sales.shipment.post',   'sales', 'Ship reserved goods to customers');
