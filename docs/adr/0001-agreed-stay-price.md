# Preserve the agreed stay price independently of the listing

Store the ordered runs of equal nightly rates on each quote and copy them into the hold when accepted. A quote can expire and be deleted while its hold, booking and payment history still need the agreement. Derive the stored total from the runs using integer grosz and check payment against that amount.

## Consequences

- A changed breakdown requires a new quote even if the total is unchanged. Consecutive nights at the same price form one run, so equivalent pricing rules produce the same agreement.
- No averaging or rounding is needed. The existing date limits (years 1–9999) and positive 32-bit nightly amounts keep the largest total below the JavaScript safe integer limit. The number of runs scales with rate changes.
- V34 populates existing rows from their own historic rates and supports older flat-rate writers. Deploy readers of the agreed total before admitting variable prices. Once mixed stays exist, rollback requires a reader that understands them.

## Release and rollback

1. Rehearse V34–V36 on a recent copy of the database. Measure the lock time and disk space required for the backfill and stored totals. V35 adds non-overlapping rate ranges. V36 changes the query plan without changing the pricing rules.
2. Deploy the compatible reader build (`05df8c2`) across the API, payment workers and web client before deploying the owner rate endpoints. Retire old workers and refresh open tabs. Keep this build available for rollback.
3. Run [the agreed-price audit](../../ops/agreed-price-audit.sql) and [the refund audit](../../ops/refund-audit.sql). Investigate every returned row before enabling writes. Repeat the checks after the first mixed stay. A Friday at 250 PLN and Saturday at 350 PLN must still refund 600 PLN after the owner removes Saturday's rate.
4. If owner changes must stop, return to the compatible reader build and keep the migrated schema and existing ranges. It continues pricing stays using the saved ranges. Removing a range changes future estimates and may invalidate outstanding quotes. Existing holds retain their terms.
