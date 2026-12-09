CREATE SCHEMA IF NOT EXISTS inventory;
GRANT USAGE ON SCHEMA inventory TO stanford_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA inventory
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stanford_app;

-- Units of measure are tenant-wide. decimal_places is the precision quantities in this unit may carry:
-- never assume every unit uses two decimals (pieces: 0, kilograms: 3).
CREATE TABLE inventory.units_of_measure (
                                            id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                            tenant_id      UUID        NOT NULL REFERENCES platform.tenants(id),
                                            code           TEXT        NOT NULL,
                                            name           TEXT        NOT NULL,
                                            decimal_places SMALLINT    NOT NULL,
                                            status         TEXT        NOT NULL DEFAULT 'ACTIVE',
                                            created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
                                            created_by     UUID        NOT NULL REFERENCES identity.users(id),
                                            updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
                                            updated_by     UUID        NOT NULL REFERENCES identity.users(id),
                                            version        BIGINT      NOT NULL DEFAULT 0,
                                            CONSTRAINT uom_decimals_valid CHECK (decimal_places BETWEEN 0 AND 6),
                                            CONSTRAINT uom_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                            CONSTRAINT uom_tenant_id_uq UNIQUE (tenant_id, id),
                                            CONSTRAINT uom_tenant_code_uq UNIQUE (tenant_id, code)
);

CREATE TABLE inventory.product_categories (
                                              id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                              tenant_id  UUID        NOT NULL REFERENCES platform.tenants(id),
                                              company_id UUID        NOT NULL,
                                              name       TEXT        NOT NULL,
                                              status     TEXT        NOT NULL DEFAULT 'ACTIVE',
                                              created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                              created_by UUID        NOT NULL REFERENCES identity.users(id),
                                              updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                              updated_by UUID        NOT NULL REFERENCES identity.users(id),
                                              version    BIGINT      NOT NULL DEFAULT 0,
                                              CONSTRAINT product_categories_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                              CONSTRAINT product_categories_tenant_id_uq UNIQUE (tenant_id, id),
                                              CONSTRAINT product_categories_tenant_company_id_uq UNIQUE (tenant_id, company_id, id),
                                              FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);
CREATE UNIQUE INDEX product_categories_name_uq ON inventory.product_categories (tenant_id, company_id, lower(name));

CREATE TABLE inventory.products (
                                    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                    tenant_id   UUID        NOT NULL REFERENCES platform.tenants(id),
                                    company_id  UUID        NOT NULL,
                                    sku         TEXT        NOT NULL,
                                    name        TEXT        NOT NULL,
                                    description TEXT,
                                    category_id UUID,
                                    base_uom_id UUID        NOT NULL,
                                    kind        TEXT        NOT NULL DEFAULT 'GOODS',
                                    tracking    TEXT        NOT NULL DEFAULT 'NONE',
                                    status      TEXT        NOT NULL DEFAULT 'ACTIVE',
                                    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                    created_by  UUID        NOT NULL REFERENCES identity.users(id),
                                    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                    updated_by  UUID        NOT NULL REFERENCES identity.users(id),
                                    version     BIGINT      NOT NULL DEFAULT 0,
                                    CONSTRAINT products_kind_valid CHECK (kind IN ('GOODS','SERVICE')),
                                    CONSTRAINT products_tracking_valid CHECK (tracking IN ('NONE','BATCH','SERIAL')),
                                    CONSTRAINT products_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                    CONSTRAINT products_service_untracked CHECK (kind = 'GOODS' OR tracking = 'NONE'),
                                    CONSTRAINT products_tenant_id_uq UNIQUE (tenant_id, id),
                                    CONSTRAINT products_tenant_company_sku_uq UNIQUE (tenant_id, company_id, sku),
                                    FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id),
    -- optional category, but it must belong to the SAME company
                                    FOREIGN KEY (tenant_id, company_id, category_id) REFERENCES inventory.product_categories (tenant_id, company_id, id),
                                    FOREIGN KEY (tenant_id, base_uom_id) REFERENCES inventory.units_of_measure (tenant_id, id)
);
CREATE INDEX products_company_sku_idx ON inventory.products (tenant_id, company_id, sku);

DO $$
    DECLARE t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY['units_of_measure','product_categories','products'] LOOP
                EXECUTE format('ALTER TABLE inventory.%I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('ALTER TABLE inventory.%I FORCE ROW LEVEL SECURITY', t);
                EXECUTE format(
                        'CREATE POLICY %I ON inventory.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
                        t || '_tenant', t);
            END LOOP;
    END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
                                                                 ('inventory.product.read',   'inventory', 'View products, categories and units of measure'),
                                                                 ('inventory.product.manage', 'inventory', 'Create and edit products, categories and units of measure');