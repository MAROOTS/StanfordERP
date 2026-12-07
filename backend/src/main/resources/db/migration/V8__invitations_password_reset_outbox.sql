-- ===== Invitations (tenant-owned) =====
CREATE TABLE identity.invitations (
                                      id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                      tenant_id        UUID        NOT NULL REFERENCES platform.tenants(id),
                                      email            TEXT        NOT NULL,
                                      token_hash       TEXT        NOT NULL,
                                      invited_by       UUID        NOT NULL REFERENCES identity.users(id),
                                      status           TEXT        NOT NULL DEFAULT 'PENDING',
                                      expires_at       TIMESTAMPTZ NOT NULL,
                                      accepted_at      TIMESTAMPTZ,
                                      accepted_user_id UUID REFERENCES identity.users(id),
                                      created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
                                      updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
                                      version          BIGINT      NOT NULL DEFAULT 0,
                                      CONSTRAINT invitations_status_valid CHECK (status IN ('PENDING','ACCEPTED','REVOKED')),
                                      CONSTRAINT invitations_tenant_id_uq UNIQUE (tenant_id, id)
);
CREATE UNIQUE INDEX invitations_token_hash_uq ON identity.invitations (token_hash);
-- one open invitation per email per tenant
CREATE UNIQUE INDEX invitations_pending_email_uq ON identity.invitations (tenant_id, lower(email)) WHERE status = 'PENDING';

CREATE TABLE identity.invitation_roles (
                                           tenant_id     UUID NOT NULL,
                                           invitation_id UUID NOT NULL,
                                           role_id       UUID NOT NULL,
                                           PRIMARY KEY (invitation_id, role_id),
                                           FOREIGN KEY (tenant_id, invitation_id) REFERENCES identity.invitations (tenant_id, id) ON DELETE CASCADE,
                                           FOREIGN KEY (tenant_id, role_id)       REFERENCES identity.roles (tenant_id, id) ON DELETE CASCADE
);

ALTER TABLE identity.invitations ENABLE ROW LEVEL SECURITY;
ALTER TABLE identity.invitations FORCE ROW LEVEL SECURITY;
CREATE POLICY invitations_tenant ON identity.invitations
    USING      (tenant_id = platform.current_tenant_id())
    WITH CHECK (tenant_id = platform.current_tenant_id());
-- The one controlled cross-tenant read: a person holding the secret token (no session yet) may SEE that single row.
-- The accept flow sets app.invite_token_hash for one transaction, then switches to the invitation's tenant.
CREATE POLICY invitations_by_token ON identity.invitations FOR SELECT
    USING (token_hash = NULLIF(current_setting('app.invite_token_hash', true), ''));

ALTER TABLE identity.invitation_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE identity.invitation_roles FORCE ROW LEVEL SECURITY;
CREATE POLICY invitation_roles_tenant ON identity.invitation_roles
    USING      (tenant_id = platform.current_tenant_id())
    WITH CHECK (tenant_id = platform.current_tenant_id());

-- ===== Password reset (global, like sessions) =====
CREATE TABLE identity.password_reset_tokens (
                                                id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                                user_id    UUID        NOT NULL REFERENCES identity.users(id),
                                                token_hash TEXT        NOT NULL,
                                                expires_at TIMESTAMPTZ NOT NULL,
                                                used_at    TIMESTAMPTZ,
                                                created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX password_reset_token_hash_uq ON identity.password_reset_tokens (token_hash);
CREATE INDEX password_reset_user_idx ON identity.password_reset_tokens (user_id, created_at DESC);

-- ===== Transactional outbox: a system queue. No tenant column, never exposed through the API. =====
CREATE TABLE platform.outbox_events (
                                        id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                        event_type      TEXT        NOT NULL,
                                        payload         JSONB       NOT NULL,
                                        status          TEXT        NOT NULL DEFAULT 'PENDING',
                                        attempts        INT         NOT NULL DEFAULT 0,
                                        next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                                        locked_until    TIMESTAMPTZ,
                                        last_error      TEXT,
                                        created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
                                        processed_at    TIMESTAMPTZ,
                                        CONSTRAINT outbox_status_valid CHECK (status IN ('PENDING','PROCESSING','SENT','DEAD'))
);
CREATE INDEX outbox_due_idx   ON platform.outbox_events (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX outbox_lease_idx ON platform.outbox_events (locked_until)    WHERE status = 'PROCESSING';
REVOKE DELETE ON platform.outbox_events FROM stanford_app;   -- retention is a controlled job, later