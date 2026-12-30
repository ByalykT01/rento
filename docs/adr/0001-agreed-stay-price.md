# Preserve the agreed stay price independently of the listing

Store the ordered runs of equal nightly rates on each quote and copy them into the hold when accepted. A quote can expire and be deleted while its hold, booking and payment history still need the agreement. Derive the stored total from the runs using integer grosz and check payment against that amount.

## Consequences

- A changed breakdown requires a new quote even if the total is unchanged. Consecutive nights at the same price form one run, so equivalent pricing rules produce the same agreement.
- No averaging or rounding is needed. The existing date limits (years 1–9999) and positive 32-bit nightly amounts keep the largest total below the JavaScript safe integer limit. The number of runs scales with rate changes.
- V34 populates existing rows from their own historic rates and supports older flat-rate writers. Deploy readers of the agreed total before admitting variable prices. Once mixed stays exist, rollback requires a reader that understands them.
