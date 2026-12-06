CREATE TABLE platform.tenants (
                                  id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                  slug        TEXT        NOT NULL,
                                  name        TEXT        NOT NULL,
                                  status      TEXT        NOT NULL DEFAULT 'TRIAL',
                                  created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                  updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
                                  version     BIGINT      NOT NULL DEFAULT 0,
                                  CONSTRAINT tenants_slug_format CHECK (slug ~ '^[a-z0-9][a-z0-9-]{1,62}$'),
                                  CONSTRAINT tenants_status_valid CHECK (status IN ('TRIAL','ACTIVE','SUSPENDED','CLOSED'))
);
CREATE UNIQUE INDEX tenants_slug_uq ON platform.tenants (slug);