# ADR-0005: Confirming a sales order reserves stock; shipping uses the reservation

- Status: Accepted

## Decision
1. One document from first draft to last shipment. A quotation is a state of the order with its own number (`QT-`), so
   nothing is copied from one document to another. Revising a quotation takes the number away; quoting again gives a new one.
2. Confirming reserves what is free in the order's warehouse and backorders the rest. It never fails for lack of stock.
   Available is on hand minus reserved.
3. Inventory owns reservations. `stock_balances.reserved` is a running total, changed while the balance row is locked,
   with a check constraint that it never exceeds on hand. A deferred trigger compares it with the reservations at commit.
4. The check covers every way stock can leave. An issue, transfer, adjustment or supplier return that would use reserved
   stock is refused with `stock_reserved`.
5. Only reserved stock can be shipped. A shipment lowers the reservation and posts an ISSUE to the ledger in one transaction.
6. Cancelling (before anything ships) or closing (after) releases what is still reserved.
7. A price list has one currency, and a customer's list must be in the customer's currency (a foreign key enforces it).
   Prices are copied onto the order, so later changes do not affect it. A price typed on the order wins.
8. Locks are always taken in the same order: the order, its number counter, then balances sorted by product.
9. Document numbering, exchange terms and line amounts moved from procurement to `platform.document`, shared by both.

## Consequences
- New stock is not handed to backorders by itself. Someone presses "Reserve stock", first come first served.
- A stock count that finds less than is reserved cannot be posted until an order gives up its reservation, which today
  means cancelling or closing it.
- A shipment cannot be undone and customer returns do not exist yet.
- Shipments carry no unit cost until valuation (step 15). There are no credit limits until receivables (step 17).
- Only stockable goods can be sold, as in purchasing. For batches and serial numbers see ADR-0008.
