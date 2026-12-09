-- Platform operators run the SaaS itself (provision and suspend organizations). They are NOT tenant users:
-- being an operator grants no access to any organization's data.
ALTER TABLE identity.users ADD COLUMN platform_operator BOOLEAN NOT NULL DEFAULT FALSE;

-- Only a database administrator can create or change an operator. The application role cannot grant it to
-- itself, even through a bug or an injection: it simply has no privilege on that column.
REVOKE INSERT, UPDATE ON identity.users FROM stanford_app;
GRANT INSERT (id, email, display_name, password_hash, email_verified_at, status) ON identity.users TO stanford_app;
GRANT UPDATE (display_name, password_hash, email_verified_at, status, failed_login_count, locked_until,
              last_login_at, updated_at, version) ON identity.users TO stanford_app;