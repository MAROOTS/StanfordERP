
# ADR-0002: Stock is an immutable ledger with a transactional snapshot

- Status: Accepted

## Decision
1. `inventory.stock_movements` is the source of truth: signed quantities, append-only (no privilege, no policy, and a
   trigger that blocks UPDATE, DELETE and TRUNCATE for everyone). Mistakes are corrected by new movements.
2. `inventory.stock_balances` is a snapshot maintained in the SAME transaction. It can be rebuilt from the ledger, and a
   reconciliation check reports any difference.
3. Negative stock is not allowed. It is enforced by a database CHECK constraint, so no code path can bypass it.
4. Increases use an upsert; decreases use a conditional UPDATE. PostgreSQL checks CHECK constraints on the proposed row
   before ON CONFLICT is considered, so a negative upsert would fail even when stock exists.
5. Rows are locked in a fixed order (by warehouse id). Measured: 40 opposite transfers, 0 deadlocks ordered, 27 unordered.
6. Postings take an optional idempotency key, unique per tenant. A retry returns the original; a reused key with
   different details is a conflict.

## Consequences
- Batch and serial tracking, reservations, costing and source documents are additive migrations on this foundation.
- Quantities are exact decimal strings in the API and are validated against each unit's decimal places.