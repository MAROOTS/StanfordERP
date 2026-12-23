# ADR-0004: Receipts are taken back by new documents, never edited

- Status: Accepted

## Decision
1. Two kinds, because they are different events. A CORRECTION (`GRC-`) says the receipt was wrong; a RETURN (`RTS-`)
   says the goods arrived and were sent back. Either may cover part of one receipt.
2. A correction always makes the order wait for the goods again. A return does so only when a replacement is expected.
3. A correction leaves the receipt's own warehouse as an ADJUSTMENT. A return is an ISSUE from whichever warehouse holds
   the goods now. Both use the receipt's unit cost.
4. Neither can take back more than is left of the receipt line, or more than is in stock.
5. The status follows from the lines, so an order can step back from RECEIVED to PARTIALLY_RECEIVED or APPROVED. With
   everything taken back it can be cancelled. A CLOSED order accepts both kinds but stays closed.
6. Received and returned totals are running totals. A deferred constraint trigger compares them with the receipt and
   return documents at commit, so they cannot drift.

## Consequences
- If the goods have already been sold or used, stock has to be put right first; the correction is then possible.
- A return records no money. The supplier's credit note arrives with payables.
- A correction or return cannot itself be undone. If a correction was wrong, receive the goods again on the order (not
  possible once it is closed).
