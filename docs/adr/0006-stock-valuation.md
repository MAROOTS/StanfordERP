# ADR-0006: Stock is valued at a moving average, in the order movements are posted

- Status: Accepted

## Decision
1. One average cost per product and company, across its warehouses. A transfer changes no value.
2. Values live in a second append-only ledger, `inventory.stock_value_entries`: one entry for every movement except
   transfers. A deferred trigger refuses any other movement that has no entry, so no code path can skip costing.
3. Movements are costed in the order they are posted, whatever date they carry. A late entry affects the average from
   then on and never changes a cost already recorded.
4. Values are in the base currency, rounded half up to its decimals. The last unit out takes the value that is left, so
   zero stock is always worth zero.
5. Stock coming in uses its own cost, or the average when none is given (the last known one if nothing is on hand). With
   no known cost it is refused. Purchase receipts always bring their cost, before tax.
6. Stock going out leaves at the average. A receipt correction or supplier return leaves at the receipt's cost, so that
   correcting a mispriced receipt undoes it. If the remaining stock is worth less than that, it leaves at the average.
7. A revaluation sets the cost of what is on hand, with a reason and an audit event. It changes no past entry.
8. Each entry continues from the one before it, and the running totals must equal the last entry; the database checks both.
9. A product's value row is locked before its balance rows, and products in a fixed order, so postings cannot deadlock.
10. Seeing and changing costs are permissions of their own, separate from handling stock.

## Opening values
Stock on hand when this was introduced opened at the average of its costed receipts less what was taken back. Stock
received without a cost opened at zero, marked "cost unknown". Give it a cost before receiving more of it, or the new
receipts will be averaged with the zero.

## Consequences
- Movements of one product now wait for each other across all warehouses of a company.
- For a supplier return valued at the average, the difference from the supplier's credit is a price variance for the accounting step.
- Freight and duty are not added to the cost of receipts yet. FIFO, batches, serial numbers and stock counts are not built.
