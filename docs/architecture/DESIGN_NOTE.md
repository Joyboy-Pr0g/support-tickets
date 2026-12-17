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

## Ticket lists

There is one list endpoint per role, each with its own filter record:

| Endpoint | Roles | Filters |
| --- | --- | --- |
| `GET /api/tickets/mine` | CUSTOMER | `search`, `status` |
| `GET /api/tickets/agent` | AGENT | `search`, `status`, `priority`, `category` |
| `GET /api/tickets/admin` | ADMIN, SUB_ADMIN | `search`, `status`, `priority`, `category`, `aiStatus`, `reporterId`, `assigneeId` |

All three also take `size` (10 to 100) and `cursor`.

### Search covers title and description

`search` matches tickets whose title **or** description contains the text, ignoring case. The text is trimmed, and `%`, `_` and `!` are escaped (`LikeUtil.escapeLike`), so they match literally instead of acting as wildcards.

### Unknown and forbidden filters

The two kinds of input are handled differently.

- **JSON request bodies** reject unknown fields. `fail-on-unknown-properties: true` makes Jackson throw, and `GlobalExceptionHandler.handleHttpMessageNotReadable` turns that into a 400 with `Unknown field '<name>'`. An invalid enum value in a body gets a 400 that lists the allowed values.
- **List filters are query parameters** (`@ModelAttribute`), and Spring binds only the parameters that match a field of the filter record. A parameter that is not on the record is **ignored**, not rejected. This covers filters the role is not allowed to use, such as `reporterId` on `/mine` or `assigneeId` on `/agent`.

A forbidden filter can never widen the results, because the scope comes from the logged-in user, not from the request. `/mine` always filters on `reporter = me`, and `/agent` always filters on `assignee = me` (`TicketSpecification.forCustomer` / `forAgent`). The tests `customerSeesOnlyOwnTicketsEvenWhenAskingForOthers` and `agentSeesOnlyAssignedTicketsEvenWhenAskingForOthers` check this.

A known filter with a bad value is rejected with 400: an unknown enum value, `size` outside 10 to 100, a non-positive `reporterId`/`assigneeId`, or a cursor that cannot be decoded.

### Description preview in lists

List responses carry only the first 150 characters of the description (`TicketMapper.PREVIEW_LENGTH`). A longer description is cut, trailing whitespace is stripped, and `...` is appended. This keeps list pages small. The full description comes from the single-ticket endpoints (`GET /api/tickets/{id}/customer|agent|admin`).

`TicketListMapper` was merged into `TicketMapper`. Each `toAdmin` / `toAgent` / `toCustomer` method has an overload with a flag: the single-ticket endpoints call the one-argument version and get the full description, and the list endpoints pass `false` and get the preview.

### One cursor helper for every list

Tickets, users and comments all page the same way: fetch `size + 1` rows ordered by `(createdAt DESC, id DESC)`, keep `size`, and build the next cursor from the last row. That code was copied in each service. It now lives in `CursorUtils.buildCursorPage(list, size)`, which returns a `CursorPage(list, hasNext, cursor)`.

Any entity that implements `CursorUtils.cursorable` (`getCreatedAt()` and `getId()`) can be paged with it. `Ticket`, `User` and `Comment` implement it.

### Loading reporter and assignee: a dynamic entity graph with `project(...)`

`Ticket.reporter` and `Ticket.assignee` are `LAZY`. Without fetching them, the mapper loaded each different user on the page with its own query (N+1). The admin list with 5 customers and 3 agents ran 10 queries.

Each role's list now names what it needs, and `TicketService.list` turns that into a dynamic entity graph through the fluent `findBy` query:

```java
var tickets = ticketRepository.findBy(specification, q -> {
    var query = q.sortBy(NEWS_FIRST).limit(size + 1);
    return fetch.length == 0 ? query.all() : query.project(fetch).all();
});
```

| List | `fetch` | Why |
| --- | --- | --- |
| Customer (`/mine`) | none | The response has no reporter or assignee |
| Agent (`/agent`) | `"reporter"` | The response shows the reporter; the assignee is the agent |
| Admin (`/admin`) | `"reporter"`, `"assignee"` | The response shows both |

Options considered:

| | 1. Fetch join in the Specification | 2a. `@EntityGraph` on a repository method | 2b. `project(...)` graph (chosen) |
| --- | --- | --- | --- |
| Queries for the admin list | 1 | 1 + `COUNT` | 1 |
| Works with the cursor `findBy` (`limit(size + 1)`) | Yes | No: needs `findAll(Specification, Pageable)`, which returns a `Page` | Yes |
| Customer list gets joins it does not need | No | Yes: one shared override for all roles | No |
| Join type | Written by hand; an `INNER` join on `assignee` silently drops unassigned tickets | Chosen by Hibernate | Chosen by Hibernate |
| Needs a guard so the fetch is not applied to a count query | Yes | No | No |
| Specification only decides which rows | No: it also decides what to load | Yes | Yes |
| Where "what to load" is decided | Inside each role's Specification | On the repository method | At the service call |

With an entity graph, Hibernate picks the join from the mapping: `LEFT JOIN` for `assignee` (nullable) and `INNER JOIN` for `reporter` (`optional = false`, so every ticket has one). No ticket can disappear from the list, and nobody has to remember to write `LEFT`.

`project(...)` keeps the Specifications about **which** tickets a role may see, and leaves **what to load** to the service that knows what the response needs.

### Known limit: search is a full table scan

`search` becomes `lower(title) LIKE '%x%' OR lower(description) LIKE '%x%'`. A pattern with a leading `%` cannot use a normal B-tree index, so PostgreSQL scans every row the other filters leave. **This is accepted for now**: ticket volume is small, and on `/mine` and `/agent` the reporter or assignee filter narrows the rows first.

If search gets slow, the options are a `pg_trgm` GIN index on `lower(title)` and `lower(description)`, which supports `LIKE '%x%'`, or full-text search with a `tsvector` column.

## Comments

Comments live under their ticket: `/api/tickets/{ticketId}/comments`.

| Method | Path | Who |
| --- | --- | --- |
| `POST` | `/` | Anyone who can see the ticket, if its status allows it (see below) |
| `GET` | `/?cursor=` | Anyone who can see the ticket |
| `PATCH` | `/{id}` | The comment's author |
| `DELETE` | `/{id}` | The comment's author |
| `PATCH` | `/{id}/redact` | ADMIN, SUB_ADMIN |
| `GET` | `/{id}/history` | ADMIN, SUB_ADMIN |

There is no "get one comment" endpoint. Comments are always read as a list.

`Ticket` has no `List<Comment>`. Comments are loaded only through `CommentRepository`, so loading a ticket never pulls its whole conversation.

### Who can see a ticket's comments

`CommentService.findVisibleTicket` decides this once, for every comment endpoint:

| Caller | Can see |
| --- | --- |
| CUSTOMER | Tickets they reported |
| AGENT | Tickets **currently** assigned to them |
| ADMIN, SUB_ADMIN | Every ticket |

Anyone else gets the same 404 as for a ticket that does not exist, so the response does not reveal that the ticket exists. Because the agent check uses the current assignee, an agent loses all access to a ticket's comments (read, write, edit, delete) as soon as the ticket is reassigned.

### Who can write

| Caller | Allowed ticket statuses |
| --- | --- |
| CUSTOMER | `OPEN`, `ASSIGNED` |
| AGENT, ADMIN, SUB_ADMIN | `ASSIGNED`, `RESOLVED` |

- Nobody can comment on a `CLOSED` ticket.
- A customer cannot comment on a `RESOLVED` ticket. The error tells them to reject the resolution first, which moves the ticket back to `ASSIGNED`.
- Staff cannot comment on an `OPEN` ticket. An admin assigns it (to themselves or an agent) first.

### Internal notes

Staff can send `"internal": true` to write a note the customer never sees.

- A customer's `internal` value is ignored: their comment is always saved with `internal = false`.
- A missing `internal` means `false`.
- Editing cannot change the flag. `EditCommentRequest` has only `body`, and an unknown field such as `internal` is rejected by `fail-on-unknown-properties`.
- The customer filter (`internal = false`) is added in one place, `CommentSpecification.paginatie`, when the caller is a customer.
- A customer who sends an internal note's id to `PATCH` or `DELETE` gets the same 404 as for a comment that does not exist.

### Edit and delete: author only, 5 minutes

- Only the author can edit or delete, and only within 5 minutes of `createdAt`. An admin cannot edit someone else's comment either. Admins have redaction for moderation.
- Not allowed on a deleted or redacted comment, or when the ticket is `CLOSED`.
- An edit with the same body (after trimming) is rejected.
- Each change writes a `comment_history` row in the same transaction: `EDITED` with the previous body, or `DELETED` with the body before deletion.
- A deleted comment stays in the list with the body `Comment has been deleted`, so the conversation keeps its shape.

The time limit uses an injected `java.time.Clock` (`ClockConfig`, `Clock.systemUTC()`), never `Instant.now()`. The service passes `Instant.now(clock)` into `Comment.edit`, `delete` and `redacted`, and the entity uses that time for the check and for `deletedAt` / `redactedAt`. Tests replace the bean with a clock they can move, so "6 minutes later" needs no `sleep`.

### Redaction (moderation)

ADMIN and SUB_ADMIN can redact any comment at any time, including one the author already deleted. Redaction is for content that must disappear, such as a password or card number posted by mistake.

- `body` becomes `''`, `redactedAt` is set, and `deletedAt` is set if it was still empty.
- A `REDACTED` history row is written with `old_body = NULL`. The database enforces this with `chk_comment_history_redacted_body`.
- Every earlier history row of that comment (`EDITED`, `DELETED`) also gets `old_body = NULL`. Otherwise an earlier version of the secret would survive in the history.
- Redacting twice is rejected.
- A redacted comment is left out of the list completely (`redactedAt IS NULL` in the specification).

The redact and history endpoints take `{ticketId}` in the path but do not check it. Only admins can call them, and admins can see every ticket, so the check would add nothing.

### Comment list

- Newest first on `(createdAt DESC, id DESC)`, through the shared cursor helper.
- The page size is fixed at 20. A `size` parameter is ignored. This is a support conversation, not a chat app, and the client should not be able to ask for 100 messages at once.
- The author's name comes from `project("author")` on the `findBy` query, the same dynamic entity graph as the ticket lists. Listing 20 comments by 5 different authors runs the same number of queries as 20 comments by one author.

## Ticket action history

`GET /api/tickets/{id}/actions` returns the ticket's `ticket_actions` rows (`CREATED`, `ASSIGNED`, `STATUS_CHANGED`, and so on) with old and new values.

`TicketActionType` also has `TAG_ADDED` and `TAG_REMOVED`, for the tags feature. `V7__create_tags_and_tickets_tags_tables.sql` creates the `tags` and `ticket_tags` tables. The Java side of tags is not built yet.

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
