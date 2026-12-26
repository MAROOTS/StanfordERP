# ADR-0007: A stock count posts differences, after a second person approves

- Status: Accepted

## Decision
1. A count covers one warehouse, or one category in it. The sheet starts with what the system says is there; goods found
   that are not on it can be added. A warehouse has at most one open count, enforced by a unique index.
2. Each line keeps the system's quantity at the moment it is counted. What is posted is the difference, so goods may
   be sold and received while people count, and between counting and approval.
3. A correction made after a line was counted (an adjustment, a receipt correction) may have fixed the same mistake.
   Posting is then refused until the line is counted again. The line remembers the product's last value entry, and the
   check runs under the product's value lock, so a race cannot slip through.
4. Not counted is not zero. Uncounted lines keep their stock, and submitting with some left has to be agreed to.
5. The system's quantity is hidden until a line has been counted, so that it does not suggest the answer.
6. Nobody who counted a line or submitted the count may approve it, unless the company allows it; such counts are marked
   as self-approved. The database checks this too.
7. Approval posts every difference or none, as ADJUSTMENT movements through the same ledger and valuation as any other
   movement. They carry the date of counting, the line's note or else the reason for the count, and the count's number.
   At commit the database compares the posted count with its movements, in both directions.
8. Losses leave at the average cost and found goods come in at it. If no cost is known, the approver enters one.
9. Many people can enter counts at once. Entries carry a version, and replacing an entry leaves an audit event with the
   old one.

## Consequences
- Goods that moved before the count but are recorded after it still look like a difference. Record them first.
- A count that would leave less than is reserved for sales orders cannot be posted until an order is cancelled or closed,
  or the line is cleared.
- A posted count cannot be undone; a new count or an adjustment corrects it.
- At most 5,000 products per count. Larger warehouses count by category.
- Counts are by product. Batches and serial numbers will add their own lines.
