# ADR-0008: Batches and serial numbers explain the ledger; orders still reserve quantities

- Status: Accepted

## Decision
1. A product is tracked by batch, by serial number, or not at all. That is fixed when it is created. A batch holds any
   quantity and may have an expiry date; a serial number is one unit. Both are stored as "lots", unique per product, in
   capitals and without surrounding blanks.
2. Every movement of a tracked product names its lots, and they add up to the movement. The service checks this first and
   the database checks it again at commit. The movement stays the one record of quantity and cost: lots say which goods
   they were, so valuation is unchanged and an average cost is still per product.
3. `stock_lot_balances` is a snapshot like `stock_balances`, and at commit the two must agree. "Verify ledger" also adds
   every lot up again from its movements. A partial unique index keeps a serial number in one place at a time; it may
   leave and come back.
4. The API never picks lots by itself. The screens suggest the batch that expires soonest, and whoever handles the goods
   confirms or changes it.
5. Expired means past its last day, on the company's own calendar. Expired stock is on hand but not available: orders
   cannot reserve it and shipments refuse it. It can still be received, moved, returned, counted and thrown away. For a
   shipment entered late, what decides is the day the goods left.
6. Orders reserve a quantity of the product, not particular lots, so any good batch can fill any order. Other movements may
   not take good stock below what is reserved, even when expired stock would cover it on paper.
7. A return or correction can only take what its own receipt line brought in, lot by lot.
8. A stock count has a line for each lot. The check for later corrections looks at that lot only. What was found is posted
   before what is missing, so goods booked under the wrong batch are no shortage.
9. An expiry date can be corrected with a reason, by people who may adjust stock. The rest of a lot never changes.

## Consequences
- Reserved stock can expire on the shelf. The order keeps its reservation, "available" turns negative, and a new delivery
  can fill it. Until then the expired goods cannot be written off below what is reserved, unless the order is cancelled
  or closed.
- A lot has no cost of its own. Costing by batch would be a different valuation method.
- At most 500 lots per line of a movement or document. Larger deliveries are entered in parts.
- A tracked product cannot become untracked, or the other way round. That needs a new product.
