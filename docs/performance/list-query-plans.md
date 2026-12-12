# Ticket list query plans

`EXPLAIN ANALYZE` of the three ticket list endpoints on a local PostgreSQL 18 database. Run on 2026-12-12.

## Setup

- The dev-profile `TicketSeeder` created 5 customers, 3 agents and 20 tickets. [seed-50k-tickets.sql](seed-50k-tickets.sql) then added 50,000 tickets with `generate_series`, for 50,020 in total.
- Each customer reports about 10,000 tickets, and each agent has about 11,170 assigned. 16,505 tickets are `OPEN` with no assignee.
- Status mix: `OPEN`, `ASSIGNED` and `CLOSED` about 16,500 each, and `RESOLVED` 505 (1%, the rare status).
- Each query is the SQL Hibernate logged for that endpoint (`org.hibernate.SQL`), captured from the `ListTickets` tests. The `?` parameters are replaced with the values shown, and `fetch first ? rows only` with 21, the default page size of 20 plus 1 to detect a next page.
- The three endpoints run different SQL, because each one fetches only the users its response shows (see "Loading reporter and assignee" in [DESIGN_NOTE.md](../architecture/DESIGN_NOTE.md)):

| Endpoint | Joins |
| --- | --- |
| `/mine` | none |
| `/agent` | `join users r1_0` (reporter) |
| `/admin` | `left join users a1_0` (assignee) and `join users r1_0` (reporter) |

## Customer list (`GET /api/tickets/mine`, reporter 11)

```sql
select t1_0.id, t1_0.ai_status, t1_0.ai_suggested_category, t1_0.ai_suggested_priority, t1_0.ai_summary,
t1_0.assignee_id, t1_0.category, t1_0.created_at, t1_0.description, t1_0.priority, t1_0.reporter_id,
t1_0.status, t1_0.title, t1_0.updated_at, t1_0.version
from tickets t1_0
where t1_0.reporter_id=11
order by t1_0.created_at desc, t1_0.id desc
fetch first 21 rows only
```

```text
Limit  (cost=0.29..16.69 rows=21 width=555) (actual time=0.040..0.123 rows=21.00 loops=1)
  Buffers: shared hit=15
  ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7737.52 rows=9909 width=555) (actual time=0.038..0.118 rows=21.00 loops=1)
        Filter: (reporter_id = 11)
        Rows Removed by Filter: 84
        Index Searches: 1
        Buffers: shared hit=15
Planning:
  Buffers: shared hit=186 dirtied=2
Planning Time: 6.886 ms
Execution Time: 0.199 ms
```

It used `idx_tickets_created_at_id` with no joins at all, walking tickets newest first and filtering on `reporter_id`; this customer owns 20% of all tickets, so 21 matches came after only 105 index entries and the planner rated this cheaper than `idx_tickets_reporter_created_at_id`.

## Agent list (`GET /api/tickets/agent`, assignee 17)

```sql
select t1_0.id, t1_0.ai_status, t1_0.ai_suggested_category, t1_0.ai_suggested_priority, t1_0.ai_summary,
t1_0.assignee_id, t1_0.category, t1_0.created_at, t1_0.description, t1_0.priority, t1_0.reporter_id, r1_0.id,
r1_0.created_at, r1_0.email, r1_0.enabled, r1_0.full_name, r1_0.password_hash, r1_0.role, r1_0.updated_at,
t1_0.status, t1_0.title, t1_0.updated_at, t1_0.version
from tickets t1_0
join users r1_0 on r1_0.id=t1_0.reporter_id
where t1_0.assignee_id=17
order by t1_0.created_at desc, t1_0.id desc
fetch first 21 rows only
```

```text
Limit  (cost=0.44..15.57 rows=21 width=1948) (actual time=0.145..0.208 rows=21.00 loops=1)
  Buffers: shared hit=24
  ->  Nested Loop  (cost=0.44..8013.35 rows=11123 width=1948) (actual time=0.144..0.206 rows=21.00 loops=1)
        Buffers: shared hit=24
        ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7737.52 rows=11123 width=555) (actual time=0.051..0.087 rows=21.00 loops=1)
              Filter: (assignee_id = 17)
              Rows Removed by Filter: 67
              Index Searches: 1
              Buffers: shared hit=14
        ->  Memoize  (cost=0.15..0.17 rows=1 width=1393) (actual time=0.005..0.005 rows=1.00 loops=21)
              Cache Key: t1_0.reporter_id
              Cache Mode: logical
              Hits: 16  Misses: 5  Evictions: 0  Overflows: 0  Memory Usage: 2kB
              Buffers: shared hit=10
              ->  Index Scan using users_pkey on users r1_0  (cost=0.14..0.16 rows=1 width=1393) (actual time=0.015..0.015 rows=1.00 loops=5)
                    Index Cond: (id = t1_0.reporter_id)
                    Index Searches: 5
                    Buffers: shared hit=10
Planning:
  Buffers: shared hit=269
Planning Time: 6.122 ms
Execution Time: 0.308 ms
```

It used `idx_tickets_created_at_id` with a filter on `assignee_id` (88 index entries for 21 matches, since this agent holds about 22% of tickets), plus `users_pkey` for the reporter join only, which Memoize cached so 21 rows needed just 5 lookups.

## Admin list, no filter (`GET /api/tickets/admin`)

```sql
select t1_0.id, t1_0.ai_status, t1_0.ai_suggested_category, t1_0.ai_suggested_priority, t1_0.ai_summary,
a1_0.id, a1_0.created_at, a1_0.email, a1_0.enabled, a1_0.full_name, a1_0.password_hash, a1_0.role,
a1_0.updated_at, t1_0.category, t1_0.created_at, t1_0.description, t1_0.priority, t1_0.reporter_id, r1_0.id,
r1_0.created_at, r1_0.email, r1_0.enabled, r1_0.full_name, r1_0.password_hash, r1_0.role, r1_0.updated_at,
t1_0.status, t1_0.title, t1_0.updated_at, t1_0.version
from tickets t1_0
left join users a1_0 on a1_0.id=t1_0.assignee_id
join users r1_0 on r1_0.id=t1_0.reporter_id
where 1=1
order by t1_0.created_at desc, t1_0.id desc
fetch first 21 rows only
```

```text
Limit  (cost=0.59..4.83 rows=21 width=3333) (actual time=0.118..0.187 rows=21.00 loops=1)
  Buffers: shared hit=26
  ->  Nested Loop  (cost=0.59..10090.98 rows=50020 width=3333) (actual time=0.117..0.184 rows=21.00 loops=1)
        Buffers: shared hit=26
        ->  Nested Loop Left Join  (cost=0.44..8853.95 rows=50020 width=1940) (actual time=0.093..0.134 rows=21.00 loops=1)
              Buffers: shared hit=16
              ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7612.47 rows=50020 width=555) (actual time=0.053..0.066 rows=21.00 loops=1)
                    Index Searches: 1
                    Buffers: shared hit=10
              ->  Memoize  (cost=0.15..0.17 rows=1 width=1393) (actual time=0.002..0.002 rows=0.81 loops=21)
                    Cache Key: t1_0.assignee_id
                    Cache Mode: logical
                    Hits: 17  Misses: 4  Evictions: 0  Overflows: 0  Memory Usage: 1kB
                    Buffers: shared hit=6
                    ->  Index Scan using users_pkey on users a1_0  (cost=0.14..0.16 rows=1 width=1393) (actual time=0.007..0.007 rows=0.75 loops=4)
                          Index Cond: (id = t1_0.assignee_id)
                          Index Searches: 3
                          Buffers: shared hit=6
        ->  Memoize  (cost=0.15..0.17 rows=1 width=1393) (actual time=0.002..0.002 rows=1.00 loops=21)
              Cache Key: t1_0.reporter_id
              Cache Mode: logical
              Hits: 16  Misses: 5  Evictions: 0  Overflows: 0  Memory Usage: 2kB
              Buffers: shared hit=10
              ->  Index Scan using users_pkey on users r1_0  (cost=0.14..0.16 rows=1 width=1393) (actual time=0.005..0.005 rows=1.00 loops=5)
                    Index Cond: (id = t1_0.reporter_id)
                    Index Searches: 5
                    Buffers: shared hit=10
Planning:
  Buffers: shared hit=264
Planning Time: 6.396 ms
Execution Time: 0.311 ms
```

It used `idx_tickets_created_at_id` and read exactly the first 21 index entries with no filter, then `users_pkey` for the assignee and reporter joins.

## Admin list, rare status (`GET /api/tickets/admin?status=RESOLVED`)

```sql
select t1_0.id, t1_0.ai_status, t1_0.ai_suggested_category, t1_0.ai_suggested_priority, t1_0.ai_summary,
a1_0.id, a1_0.created_at, a1_0.email, a1_0.enabled, a1_0.full_name, a1_0.password_hash, a1_0.role,
a1_0.updated_at, t1_0.category, t1_0.created_at, t1_0.description, t1_0.priority, t1_0.reporter_id, r1_0.id,
r1_0.created_at, r1_0.email, r1_0.enabled, r1_0.full_name, r1_0.password_hash, r1_0.role, r1_0.updated_at,
t1_0.status, t1_0.title, t1_0.updated_at, t1_0.version
from tickets t1_0
left join users a1_0 on a1_0.id=t1_0.assignee_id
join users r1_0 on r1_0.id=t1_0.reporter_id
where t1_0.status='RESOLVED'
order by t1_0.created_at desc, t1_0.id desc
fetch first 21 rows only
```

```text
Limit  (cost=0.59..353.43 rows=21 width=3333) (actual time=0.066..0.633 rows=21.00 loops=1)
  Buffers: shared hit=115
  ->  Nested Loop  (cost=0.59..7762.98 rows=462 width=3333) (actual time=0.066..0.631 rows=21.00 loops=1)
        Buffers: shared hit=115
        ->  Nested Loop Left Join  (cost=0.44..7750.01 rows=462 width=1940) (actual time=0.056..0.604 rows=21.00 loops=1)
              Buffers: shared hit=105
              ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7737.52 rows=462 width=555) (actual time=0.030..0.562 rows=21.00 loops=1)
                    Filter: ((status)::text = 'RESOLVED'::text)
                    Rows Removed by Filter: 1599
                    Index Searches: 1
                    Buffers: shared hit=99
              ->  Memoize  (cost=0.15..0.27 rows=1 width=1393) (actual time=0.001..0.001 rows=1.00 loops=21)
                    Cache Key: t1_0.assignee_id
                    Cache Mode: logical
                    Hits: 18  Misses: 3  Evictions: 0  Overflows: 0  Memory Usage: 1kB
                    Buffers: shared hit=6
                    ->  Index Scan using users_pkey on users a1_0  (cost=0.14..0.26 rows=1 width=1393) (actual time=0.005..0.005 rows=1.00 loops=3)
                          Index Cond: (id = t1_0.assignee_id)
                          Index Searches: 3
                          Buffers: shared hit=6
        ->  Memoize  (cost=0.15..0.27 rows=1 width=1393) (actual time=0.001..0.001 rows=1.00 loops=21)
              Cache Key: t1_0.reporter_id
              Cache Mode: logical
              Hits: 16  Misses: 5  Evictions: 0  Overflows: 0  Memory Usage: 2kB
              Buffers: shared hit=10
              ->  Index Scan using users_pkey on users r1_0  (cost=0.14..0.26 rows=1 width=1393) (actual time=0.002..0.002 rows=1.00 loops=5)
                    Index Cond: (id = t1_0.reporter_id)
                    Index Searches: 5
                    Buffers: shared hit=10
Planning:
  Buffers: shared hit=261
Planning Time: 6.276 ms
Execution Time: 0.701 ms
```

It used `idx_tickets_created_at_id` and discarded 1,599 non-`RESOLVED` rows to find 21 matches, because there is no index on `status`, so the rarer the status, the more rows this scan reads.
