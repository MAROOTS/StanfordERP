-- Append-only, tenant-scoped audit trail. Rows are written in the SAME transaction as the change they describe.
CREATE TABLE platform.audit_events (
                                       id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                       tenant_id           UUID        NOT NULL REFERENCES platform.tenants(id),
                                       actor_user_id       UUID        REFERENCES identity.users(id),
                                       actor_membership_id UUID,
                                       action              TEXT        NOT NULL,            -- e.g. company.created
                                       entity_type         TEXT        NOT NULL,            -- e.g. company
                                       entity_id           UUID,                            -- soft reference: the trail must outlive the record
                                       company_id          UUID,                            -- soft reference
                                       summary             JSONB       NOT NULL DEFAULT '{}'::jsonb,   -- {"before": {...}, "after": {...}}
                                       request_id          TEXT,
                                       source              TEXT        NOT NULL DEFAULT 'API',
                                       ip_address          TEXT,
                                       user_agent          TEXT,
                                       created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
                                       CONSTRAINT audit_events_source_valid CHECK (source IN ('API','SYSTEM','JOB'))
);
CREATE INDEX audit_events_tenant_time_idx   ON platform.audit_events (tenant_id, created_at DESC, id DESC);
CREATE INDEX audit_events_tenant_entity_idx ON platform.audit_events (tenant_id, entity_type, entity_id);

-- Append-only for the app role: no UPDATE, no DELETE (and no UPDATE/DELETE policies exist either).
REVOKE UPDATE, DELETE ON platform.audit_events FROM stanford_app;

ALTER TABLE platform.audit_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.audit_events FORCE ROW LEVEL SECURITY;
CREATE POLICY audit_events_select ON platform.audit_events FOR SELECT
    USING (tenant_id = platform.current_tenant_id());
CREATE POLICY audit_events_insert ON platform.audit_events FOR INSERT
    WITH CHECK (tenant_id = platform.current_tenant_id());

INSERT INTO identity.permissions (code, module, description) VALUES
    ('platform.audit.read', 'platform', 'View the audit trail');