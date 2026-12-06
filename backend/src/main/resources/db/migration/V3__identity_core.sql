-- GLOBAL tables (no tenant_id): a user identity belongs to the platform, not to one tenant.
CREATE TABLE identity.users (
                                id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                email             TEXT        NOT NULL,
                                email_verified_at TIMESTAMPTZ,
                                password_hash     TEXT,
                                display_name      TEXT        NOT NULL,
                                status            TEXT        NOT NULL DEFAULT 'ACTIVE',
                                failed_login_count INT        NOT NULL DEFAULT 0,
                                locked_until      TIMESTAMPTZ,
                                last_login_at     TIMESTAMPTZ,
                                created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
                                updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
                                version           BIGINT      NOT NULL DEFAULT 0,
                                CONSTRAINT users_status_valid CHECK (status IN ('INVITED','ACTIVE','LOCKED','DISABLED'))
);
CREATE UNIQUE INDEX users_email_uq ON identity.users (lower(email));

-- Permission catalogue: global, seeded by migrations, read-only for the app role.
CREATE TABLE identity.permissions (
                                      code        TEXT PRIMARY KEY,          -- e.g. 'inventory.product.read'
                                      module      TEXT NOT NULL,
                                      description TEXT NOT NULL
);
REVOKE INSERT, UPDATE, DELETE ON identity.permissions FROM stanford_app;

-- TENANT-OWNED tables. Each declares UNIQUE (tenant_id, id) so children can use composite FKs
-- that make cross-tenant references impossible at the database level.
CREATE TABLE identity.tenant_memberships (
                                             id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                             tenant_id   UUID        NOT NULL REFERENCES platform.tenants(id),
                                             user_id     UUID        NOT NULL REFERENCES identity.users(id),
                                             status      TEXT        NOT NULL DEFAULT 'ACTIVE',
                                             created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                             updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                             version     BIGINT      NOT NULL DEFAULT 0,
                                             CONSTRAINT memberships_status_valid CHECK (status IN ('INVITED','ACTIVE','SUSPENDED','REMOVED')),
                                             CONSTRAINT memberships_tenant_id_uq UNIQUE (tenant_id, id),
                                             CONSTRAINT memberships_tenant_user_uq UNIQUE (tenant_id, user_id)
);
CREATE INDEX memberships_user_idx ON identity.tenant_memberships (user_id);

CREATE TABLE identity.roles (
                                id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                tenant_id   UUID        NOT NULL REFERENCES platform.tenants(id),
                                name        TEXT        NOT NULL,
                                description TEXT,
                                is_system   BOOLEAN     NOT NULL DEFAULT FALSE,
                                created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                version     BIGINT      NOT NULL DEFAULT 0,
                                CONSTRAINT roles_tenant_id_uq UNIQUE (tenant_id, id)
);
CREATE UNIQUE INDEX roles_tenant_name_uq ON identity.roles (tenant_id, lower(name));

CREATE TABLE identity.role_permissions (
                                           tenant_id       UUID NOT NULL,
                                           role_id         UUID NOT NULL,
                                           permission_code TEXT NOT NULL REFERENCES identity.permissions(code),
                                           PRIMARY KEY (role_id, permission_code),
                                           FOREIGN KEY (tenant_id, role_id) REFERENCES identity.roles (tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE identity.membership_roles (
                                           tenant_id     UUID NOT NULL,
                                           membership_id UUID NOT NULL,
                                           role_id       UUID NOT NULL,
                                           PRIMARY KEY (membership_id, role_id),
                                           FOREIGN KEY (tenant_id, membership_id) REFERENCES identity.tenant_memberships (tenant_id, id) ON DELETE CASCADE,
                                           FOREIGN KEY (tenant_id, role_id)       REFERENCES identity.roles (tenant_id, id) ON DELETE CASCADE
);

-- Sessions and refresh tokens: user-scoped. Only token HASHES are stored.
CREATE TABLE identity.sessions (
                                   id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                   user_id      UUID        NOT NULL REFERENCES identity.users(id),
                                   created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
                                   last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                   expires_at   TIMESTAMPTZ NOT NULL,
                                   revoked_at   TIMESTAMPTZ,
                                   user_agent   TEXT,
                                   ip_address   TEXT
);
CREATE INDEX sessions_user_idx ON identity.sessions (user_id);

CREATE TABLE identity.refresh_tokens (
                                         id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                         session_id  UUID        NOT NULL REFERENCES identity.sessions(id) ON DELETE CASCADE,
                                         token_hash  TEXT        NOT NULL,
                                         created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                         expires_at  TIMESTAMPTZ NOT NULL,
                                         used_at     TIMESTAMPTZ,                    -- set on rotation; reuse of a used token => revoke session
                                         replaced_by UUID REFERENCES identity.refresh_tokens(id),
                                         revoked_at  TIMESTAMPTZ
);
CREATE UNIQUE INDEX refresh_tokens_hash_uq ON identity.refresh_tokens (token_hash);
CREATE INDEX refresh_tokens_session_idx ON identity.refresh_tokens (session_id);

-- Append-only security log.
CREATE TABLE identity.login_events (
                                       id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                       user_id         UUID REFERENCES identity.users(id),
                                       tenant_id       UUID REFERENCES platform.tenants(id),
                                       email_attempted TEXT,
                                       event_type      TEXT        NOT NULL,       -- LOGIN, LOGOUT, REFRESH, LOCKOUT, ...
                                       success         BOOLEAN     NOT NULL,
                                       ip_address      TEXT,
                                       user_agent      TEXT,
                                       created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX login_events_user_idx ON identity.login_events (user_id, created_at DESC);
REVOKE UPDATE, DELETE ON identity.login_events FROM stanford_app;