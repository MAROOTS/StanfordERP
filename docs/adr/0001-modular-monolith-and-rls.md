# ADR 0001: Modular monolith and row-level security

- Status: Accepted
- Date: 2026-11-30

## Context

StanfordERP needs clear domain boundaries and tenant data isolation without the operational overhead of independently deployed services.

## Decision

Start as a modular monolith. Keep business capabilities in separate Java packages and communicate across module boundaries through explicit services. Use PostgreSQL row-level security (RLS) for tenant-scoped data, with tenant context established and cleared for every database transaction.

## Consequences

- Modules can be developed and deployed together while retaining clear ownership boundaries.
- Database policies provide a second layer of tenant isolation; application authorization remains required.
- Tests and migrations must verify tenant policies and prevent connections from reusing tenant context.
- A module can be extracted later if independent scaling or deployment becomes necessary.
