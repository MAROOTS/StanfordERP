# ADR-0003: Purchase orders freeze at approval; receipts post to the ledger

- Status: Accepted

## Decision
1. Lifecycle: DRAFT, APPROVED, PARTIALLY_RECEIVED, RECEIVED, CLOSED, or CANCELLED before anything arrives. The service
   checks each transition, and a database trigger refuses any other. Content can change only in DRAFT.
2. Separation of duties: neither the creator nor the last editor may approve. A CHECK constraint enforces it. A company
   setting (off by default) allows self-approval; such orders are flagged `self_approved` and audited.
3. Over-receipt: a company tolerance (0% by default) is turned into a maximum quantity per line at approval, rounded
   down to the unit's precision, and enforced by a CHECK constraint. Later changes to the setting do not affect orders
   that are already approved.
4. A goods receipt is append-only and posts to the stock ledger in the same transaction. Ledger rows carry the source
   document, line and number, and a unique index stops one receipt line from posting twice.
5. Ledger rows carry `unit_cost` in base currency, excluding tax. Rows are immutable, so a cost that is not recorded on
   arrival could not be added when costing is built.
6. Numbers come from a counter row (`PO-2026-00001`), not a sequence, so a rollback leaves no gap. The price is that
   documents of one type in one company are numbered one at a time. The period is the calendar year in the company's
   time zone until fiscal years exist.
7. Amounts are rounded half up, per line, to the currency's own decimals. Tax is computed on the rounded net amount.
8. Lock order: purchase order, number counter, then balances by product. Creating an order or a receipt requires an
   idempotency key; a fingerprint of the request tells a retry from a reused key.

## Consequences
- Only stockable, untracked goods can be ordered. Services, and products tracked by batch or serial number, are refused.
- A wrong receipt cannot be reversed yet: stock can be corrected with an adjustment, but the order keeps the received
  quantity. Receipt reversals and supplier returns are future work.
- Tax is a percentage per line until effective-dated tax codes arrive, and the single approval step stands in for the
  workflow engine.
- Stock received by hand (not from an order) has no unit cost. Costing must decide how to value it.
