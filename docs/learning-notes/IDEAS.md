# Ideas

## Auto-close resolved tickets

Customers often don't close a ticket after it has been resolved, so it stays `RESOLVED` and keeps using one of their 3 active-ticket slots.

Idea: a scheduled job (`@Scheduled`) that closes tickets that have been `RESOLVED` for more than 24 hours without the customer closing or rejecting the resolution.

Things to decide when building it:

- **Who acted.** Record a `STATUS_CHANGED` action `RESOLVED → CLOSED` for each ticket. `acted_by` is `NOT NULL`, so it needs a system user or a nullable column.
- **When it was resolved.** `updated_at` changes on any edit (for example a priority change), so a `resolved_at` column is more reliable for the 24-hour check.
- **Concurrency.** The customer might reject the resolution at the same moment. Use a conditional update (`... WHERE status = 'RESOLVED' AND resolved_at < :cutoff`) or rely on `@Version`, so the job never closes a ticket that was just reopened.
- **Multiple app instances.** Each instance would run the job. Use a lock such as ShedLock, or make the update safe to run twice.
- **Batching.** Close tickets in batches, so one big transaction doesn't hold locks for a long time.
