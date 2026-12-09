# Design Notes

Decisions made while building the Support Ticket API, and the reasons behind them.

## Tickets

### Reopening a ticket

`PATCH /api/tickets/{id}/reopen` (ADMIN, SUB_ADMIN) only works on a `CLOSED` ticket.

- If the ticket still has its previous assignee and that user is enabled, the status goes back to `ASSIGNED` and the same agent keeps the ticket.
- If there was no assignee, or the assignee has been disabled since, the assignee is cleared and the status goes back to `OPEN`, so staff can assign it to someone else.

### Reopening and the 3-active-ticket limit

Reopening can give a customer a 4th active ticket, because it does not go through the limit check. **This is accepted on purpose.**

- The limit exists to stop customers from flooding the system. It applies to what customers do themselves (`POST /api/tickets`).
- Reopening is an admin privilege, like an admin creating a ticket for a customer (`POST /api/tickets/admin`), which also skips the limit.
- A customer cannot reopen a ticket, so they cannot use reopening to get around the limit.

### Customers can close tickets in any active status

`PATCH /api/tickets/{id}/close/customer` lets the reporter close a ticket that is `OPEN`, `ASSIGNED` or `RESOLVED`, not only `RESOLVED`. **This is intended.** A customer can withdraw a ticket they opened by mistake, or once the problem has gone away. Closing also frees one of their 3 active-ticket slots.

## Concurrency

### Lock timeout only for the reporter lock

When a customer creates a ticket, the reporter row is locked (`PESSIMISTIC_WRITE`) so that two parallel creates cannot both pass the 3-ticket limit. A lock wait must not hang forever, so it has a 5 second timeout.

The first version used `connection-init-sql: SET lock_timeout = 5s`. That applies to **every lock on every connection**, including Flyway's DDL on a busy database. It was replaced by a timeout that only lasts for the current transaction:

```java
@Query(value = "SELECT set_config('lock_timeout', '5s', true)", nativeQuery = true)
String setLocalLockTimeout();

@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("SELECT u FROM User u WHERE u.id = :id")
Optional<User> lockById(@Param("id") Long id);

default Optional<User> findByIdForUpdate(Long id) {
    setLocalLockTimeout();
    return lockById(id);
}
```

- The third argument `true` in `set_config` means "local": the setting ends when the transaction commits or rolls back, so other work on the same pooled connection is not affected.
- A `default` method in a Spring Data repository interface runs as normal Java. Spring does not create a query for it. It simply calls the two query methods in order, and each of those has its own `@Query`.
- `findByIdForUpdate` must be called inside a `@Transactional` method. Outside a transaction each statement commits on its own, so the local timeout would end before the lock query runs.
