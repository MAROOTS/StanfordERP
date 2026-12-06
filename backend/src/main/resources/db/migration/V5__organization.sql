CREATE SCHEMA IF NOT EXISTS organization;
GRANT USAGE ON SCHEMA organization TO stanford_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA organization
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stanford_app;

CREATE TABLE organization.companies (
                                        id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                        tenant_id     UUID        NOT NULL REFERENCES platform.tenants(id),
                                        code          TEXT        NOT NULL,
                                        name          TEXT        NOT NULL,
                                        legal_name    TEXT,
                                        base_currency CHAR(3)     NOT NULL,
                                        country_code  CHAR(2)     NOT NULL,
                                        timezone      TEXT        NOT NULL DEFAULT 'UTC',
                                        status        TEXT        NOT NULL DEFAULT 'ACTIVE',
                                        created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
                                        created_by    UUID        NOT NULL REFERENCES identity.users(id),
                                        updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
                                        updated_by    UUID        NOT NULL REFERENCES identity.users(id),
                                        version       BIGINT      NOT NULL DEFAULT 0,
                                        CONSTRAINT companies_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                        CONSTRAINT companies_tenant_id_uq UNIQUE (tenant_id, id),
                                        CONSTRAINT companies_tenant_code_uq UNIQUE (tenant_id, code)
);

CREATE TABLE organization.branches (
                                       id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                       tenant_id  UUID        NOT NULL REFERENCES platform.tenants(id),
                                       company_id UUID        NOT NULL,
                                       code       TEXT        NOT NULL,
                                       name       TEXT        NOT NULL,
                                       status     TEXT        NOT NULL DEFAULT 'ACTIVE',
                                       created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                       created_by UUID        NOT NULL REFERENCES identity.users(id),
                                       updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                       updated_by UUID        NOT NULL REFERENCES identity.users(id),
                                       version    BIGINT      NOT NULL DEFAULT 0,
                                       CONSTRAINT branches_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                       CONSTRAINT branches_tenant_id_uq UNIQUE (tenant_id, id),
                                       CONSTRAINT branches_tenant_company_id_uq UNIQUE (tenant_id, company_id, id),
                                       CONSTRAINT branches_tenant_company_code_uq UNIQUE (tenant_id, company_id, code),
                                       FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);

CREATE TABLE organization.departments (
                                          id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                          tenant_id  UUID        NOT NULL REFERENCES platform.tenants(id),
                                          company_id UUID        NOT NULL,
                                          branch_id  UUID,
                                          code       TEXT        NOT NULL,
                                          name       TEXT        NOT NULL,
                                          status     TEXT        NOT NULL DEFAULT 'ACTIVE',
                                          created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                          created_by UUID        NOT NULL REFERENCES identity.users(id),
                                          updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                          updated_by UUID        NOT NULL REFERENCES identity.users(id),
                                          version    BIGINT      NOT NULL DEFAULT 0,
                                          CONSTRAINT departments_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                          CONSTRAINT departments_tenant_id_uq UNIQUE (tenant_id, id),
                                          CONSTRAINT departments_tenant_company_code_uq UNIQUE (tenant_id, company_id, code),
                                          FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id),
    -- optional branch, but if present it must belong to the SAME company and tenant
                                          FOREIGN KEY (tenant_id, company_id, branch_id) REFERENCES organization.branches (tenant_id, company_id, id)
);

CREATE TABLE organization.cost_centers (
                                           id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                           tenant_id  UUID        NOT NULL REFERENCES platform.tenants(id),
                                           company_id UUID        NOT NULL,
                                           code       TEXT        NOT NULL,
                                           name       TEXT        NOT NULL,
                                           status     TEXT        NOT NULL DEFAULT 'ACTIVE',
                                           created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                           created_by UUID        NOT NULL REFERENCES identity.users(id),
                                           updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                           updated_by UUID        NOT NULL REFERENCES identity.users(id),
                                           version    BIGINT      NOT NULL DEFAULT 0,
                                           CONSTRAINT cost_centers_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                           CONSTRAINT cost_centers_tenant_id_uq UNIQUE (tenant_id, id),
                                           CONSTRAINT cost_centers_tenant_company_code_uq UNIQUE (tenant_id, company_id, code),
                                           FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id)
);

CREATE TABLE organization.warehouses (
                                         id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                         tenant_id  UUID        NOT NULL REFERENCES platform.tenants(id),
                                         company_id UUID        NOT NULL,
                                         branch_id  UUID,
                                         code       TEXT        NOT NULL,
                                         name       TEXT        NOT NULL,
                                         address    TEXT,
                                         status     TEXT        NOT NULL DEFAULT 'ACTIVE',
                                         created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                         created_by UUID        NOT NULL REFERENCES identity.users(id),
                                         updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                         updated_by UUID        NOT NULL REFERENCES identity.users(id),
                                         version    BIGINT      NOT NULL DEFAULT 0,
                                         CONSTRAINT warehouses_status_valid CHECK (status IN ('ACTIVE','ARCHIVED')),
                                         CONSTRAINT warehouses_tenant_id_uq UNIQUE (tenant_id, id),
                                         CONSTRAINT warehouses_tenant_company_code_uq UNIQUE (tenant_id, company_id, code),
                                         FOREIGN KEY (tenant_id, company_id) REFERENCES organization.companies (tenant_id, id),
                                         FOREIGN KEY (tenant_id, company_id, branch_id) REFERENCES organization.branches (tenant_id, company_id, id)
);

-- Forced RLS on every tenant-owned table in this schema.
DO $$
    DECLARE t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY['companies','branches','departments','cost_centers','warehouses'] LOOP
                EXECUTE format('ALTER TABLE organization.%I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('ALTER TABLE organization.%I FORCE ROW LEVEL SECURITY', t);
                EXECUTE format(
                        'CREATE POLICY %I ON organization.%I USING (tenant_id = platform.current_tenant_id()) WITH CHECK (tenant_id = platform.current_tenant_id())',
                        t || '_tenant', t);
            END LOOP;
    END $$;

INSERT INTO identity.permissions (code, module, description) VALUES
                                                                 ('identity.role.read',            'identity',     'View roles'),
                                                                 ('organization.company.read',     'organization', 'View companies'),
                                                                 ('organization.company.manage',  'organization', 'Create and edit companies'),
                                                                 ('organization.structure.read',  'organization', 'View branches, departments, cost centres and warehouses'),
                                                                 ('organization.structure.manage','organization', 'Create branches, departments, cost centres and warehouses');