CREATE SCHEMA IF NOT EXISTS procurement;
GRANT USAGE ON SCHEMA procurement TO stanford_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA procurement
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stanford_app;

-- Company-scoped, like products. Nothing is deleted: status goes to ARCHIVED.
CREATE TABLE procurement.suppliers (
                                       id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                       tenant_id           UUID        NOT NULL REFERENCES platform.tenants(id),
                                       company_id          UUID        NOT NULL,
                                       code                TEXT        NOT NULL,
                                       name                TEXT        NOT NULL,
                                       email               TEXT,
                                       phone               TEXT,
                                       tax_pin             TEXT,
                                       address             TEXT,
                                       payment_terms_days  INT         NOT NULL DEFAULT 0,
                                       currency            CHAR(3),
                                       status              TEXT        NOT NULL DEFAULT 'ACTIVE',
                                       created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
                                       created_by          UUID        NOT NULL REFERENCES identity.users(id),
                                       updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
                                       updated_by          UUID        NOT NULL REFERENCES identity.users(id),
                                       version             BIGINT      NOT NULL DEFAULT 0,
                                       CONSTRAINT suppliers_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                       CONSTRAINT suppliers_terms_valid CHECK (payment_terms_days BETWEEN 0 AND 365),
                                       CONSTRAINT suppliers_currency_valid CHECK (currency IS NULL OR currency ~ '^[A-Z]{3}$'),
                                       CONSTRAINT suppliers_tenant_id_uq UNIQUE (tenant_id, id),
                                       CONSTRAINT suppliers_tenant_company_id_uq UNIQUE (tenant_id, company_id, id),
                                       CONSTRAINT suppliers_tenant_company_code_uq UNIQUE (tenant_id, company_id, code),
                                       FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);
CREATE INDEX suppliers_company_name_idx ON procurement.suppliers (tenant_id, company_id, lower(name));

ALTER TABLE procurement.suppliers ENABLE ROW LEVEL SECURITY;
ALTER TABLE procurement.suppliers FORCE ROW LEVEL SECURITY;
CREATE POLICY suppliers_tenant ON procurement.suppliers
    USING (tenant_id = platform.current_tenant_id())
    WITH CHECK (tenant_id = platform.current_tenant_id());

INSERT INTO identity.permissions (code, module, description) VALUES
                                                                 ('procurement.supplier.read',   'procurement', 'View suppliers'),
                                                                 ('procurement.supplier.manage', 'procurement', 'Create and edit suppliers');