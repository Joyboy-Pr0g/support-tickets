# Ticket list query plans

`EXPLAIN ANALYZE` of the three ticket list endpoints on a local PostgreSQL 18 database. Run on 2026-12-11.

## Setup

- The dev-profile `TicketSeeder` created 5 customers, 3 agents and 20 tickets. [seed-50k-tickets.sql](seed-50k-tickets.sql) then added 50,000 tickets with `generate_series`, for 50,020 in total.
- Each customer reports about 10,000 tickets, and each agent has about 11,170 assigned. 16,505 tickets are `OPEN` with no assignee.
- Status mix: `OPEN`, `ASSIGNED` and `CLOSED` about 16,500 each, and `RESOLVED` 505 (1%, the rare status).
- The query is the SQL Hibernate generates for `TicketService.list`, with the default page size: `LIMIT 21` (20 + 1 to detect a next page). The select list is shortened to `...` below.

```sql
select ... from tickets t1_0
left join users a1_0 on a1_0.id = t1_0.assignee_id
join users r1_0 on r1_0.id = t1_0.reporter_id
where <filter>
order by t1_0.created_at desc, t1_0.id desc
fetch first 21 rows only
```

## Customer list (`GET /api/tickets/mine`)

`where t1_0.reporter_id = 11`

```text
Limit  (cost=0.58..17.78 rows=21 width=3333) (actual time=0.093..0.171 rows=21.00 loops=1)
  Buffers: shared hit=26
  ->  Nested Loop  (cost=0.58..8116.00 rows=9909 width=3333) (actual time=0.093..0.168 rows=21.00 loops=1)
        Buffers: shared hit=26
        ->  Nested Loop Left Join  (cost=0.44..7983.98 rows=9909 width=1940) (actual time=0.061..0.127 rows=21.00 loops=1)
              Buffers: shared hit=21
              ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7737.52 rows=9909 width=555) (actual time=0.029..0.076 rows=21.00 loops=1)
                    Filter: (reporter_id = 11)
                    Rows Removed by Filter: 84
                    Index Searches: 1
                    Buffers: shared hit=15
              ->  Memoize  (cost=0.15..0.17 rows=1 width=1393) (actual time=0.002..0.002 rows=0.71 loops=21)
                    Cache Key: t1_0.assignee_id
                    Cache Mode: logical
                    Hits: 17  Misses: 4  Evictions: 0  Overflows: 0  Memory Usage: 1kB
                    Buffers: shared hit=6
                    ->  Index Scan using users_pkey on users a1_0  (cost=0.14..0.16 rows=1 width=1393) (actual time=0.006..0.006 rows=0.75 loops=4)
                          Index Cond: (id = t1_0.assignee_id)
                          Index Searches: 3
                          Buffers: shared hit=6
        ->  Materialize  (cost=0.14..8.16 rows=1 width=1393) (actual time=0.002..0.002 rows=1.00 loops=21)
              Storage: Memory  Maximum Storage: 17kB
              Buffers: shared hit=5
              ->  Index Scan using users_pkey on users r1_0  (cost=0.14..8.16 rows=1 width=1393) (actual time=0.025..0.025 rows=1.00 loops=1)
                    Index Cond: (id = 11)
                    Index Searches: 1
                    Buffers: shared hit=5
Planning:
  Buffers: shared hit=285
Planning Time: 5.773 ms
Execution Time: 0.254 ms
```

It used `idx_tickets_created_at_id`, walking tickets newest first and filtering on `reporter_id`; because this customer owns 20% of all tickets, 21 matches came after only 105 index entries (0.25 ms), so the planner preferred this over `idx_tickets_reporter_created_at_id`.

## Agent list (`GET /api/tickets/agent`)

`where t1_0.assignee_id = 17`

```text
Limit  (cost=0.58..15.99 rows=21 width=3333) (actual time=0.074..0.134 rows=21.00 loops=1)
  Buffers: shared hit=29
  ->  Nested Loop  (cost=0.58..8160.55 rows=11123 width=3333) (actual time=0.073..0.132 rows=21.00 loops=1)
        Buffers: shared hit=29
        ->  Nested Loop Left Join  (cost=0.43..7884.71 rows=11123 width=1940) (actual time=0.057..0.096 rows=21.00 loops=1)
              Buffers: shared hit=19
              ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7737.52 rows=11123 width=555) (actual time=0.028..0.059 rows=21.00 loops=1)
                    Filter: (assignee_id = 17)
                    Rows Removed by Filter: 67
                    Index Searches: 1
                    Buffers: shared hit=14
              ->  Materialize  (cost=0.14..8.16 rows=1 width=1393) (actual time=0.001..0.001 rows=1.00 loops=21)
                    Storage: Memory  Maximum Storage: 17kB
                    Buffers: shared hit=5
                    ->  Index Scan using users_pkey on users a1_0  (cost=0.14..8.16 rows=1 width=1393) (actual time=0.024..0.024 rows=1.00 loops=1)
                          Index Cond: (id = 17)
                          Index Searches: 1
                          Buffers: shared hit=5
        ->  Memoize  (cost=0.15..0.17 rows=1 width=1393) (actual time=0.001..0.001 rows=1.00 loops=21)
              Cache Key: t1_0.reporter_id
              Cache Mode: logical
              Hits: 16  Misses: 5  Evictions: 0  Overflows: 0  Memory Usage: 2kB
              Buffers: shared hit=10
              ->  Index Scan using users_pkey on users r1_0  (cost=0.14..0.16 rows=1 width=1393) (actual time=0.002..0.002 rows=1.00 loops=5)
                    Index Cond: (id = t1_0.reporter_id)
                    Index Searches: 5
                    Buffers: shared hit=10
Planning:
  Buffers: shared hit=340
Planning Time: 4.878 ms
Execution Time: 0.204 ms
```

It used `idx_tickets_created_at_id` with a filter on `assignee_id`; this agent holds about 22% of tickets, so 21 matches came after 88 index entries (0.20 ms) and `idx_tickets_assignee_created_at_id` was not needed.

## Admin list, no filter (`GET /api/tickets/admin`)

`where 1=1`

```text
Limit  (cost=0.59..4.83 rows=21 width=3333) (actual time=0.068..0.126 rows=21.00 loops=1)
  Buffers: shared hit=26
  ->  Nested Loop  (cost=0.59..10090.98 rows=50020 width=3333) (actual time=0.067..0.123 rows=21.00 loops=1)
        Buffers: shared hit=26
        ->  Nested Loop Left Join  (cost=0.44..8853.95 rows=50020 width=1940) (actual time=0.054..0.093 rows=21.00 loops=1)
              Buffers: shared hit=16
              ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7612.47 rows=50020 width=555) (actual time=0.025..0.045 rows=21.00 loops=1)
                    Index Searches: 1
                    Buffers: shared hit=10
              ->  Memoize  (cost=0.15..0.17 rows=1 width=1393) (actual time=0.002..0.002 rows=0.81 loops=21)
                    Cache Key: t1_0.assignee_id
                    Cache Mode: logical
                    Hits: 17  Misses: 4  Evictions: 0  Overflows: 0  Memory Usage: 1kB
                    Buffers: shared hit=6
                    ->  Index Scan using users_pkey on users a1_0  (cost=0.14..0.16 rows=1 width=1393) (actual time=0.005..0.005 rows=0.75 loops=4)
                          Index Cond: (id = t1_0.assignee_id)
                          Index Searches: 3
                          Buffers: shared hit=6
        ->  Memoize  (cost=0.15..0.17 rows=1 width=1393) (actual time=0.001..0.001 rows=1.00 loops=21)
              Cache Key: t1_0.reporter_id
              Cache Mode: logical
              Hits: 16  Misses: 5  Evictions: 0  Overflows: 0  Memory Usage: 2kB
              Buffers: shared hit=10
              ->  Index Scan using users_pkey on users r1_0  (cost=0.14..0.16 rows=1 width=1393) (actual time=0.003..0.003 rows=1.00 loops=5)
                    Index Cond: (id = t1_0.reporter_id)
                    Index Searches: 5
                    Buffers: shared hit=10
Planning:
  Buffers: shared hit=264
Planning Time: 6.722 ms
Execution Time: 0.213 ms
```

It used `idx_tickets_created_at_id` and read exactly the first 21 index entries with no filter, which is the ideal plan (0.21 ms).

## Admin list, rare status (`GET /api/tickets/admin?status=RESOLVED`)

`where t1_0.status = 'RESOLVED'`

```text
Limit  (cost=0.59..353.43 rows=21 width=3333) (actual time=0.095..1.131 rows=21.00 loops=1)
  Buffers: shared hit=120
  ->  Nested Loop  (cost=0.59..7762.98 rows=462 width=3333) (actual time=0.093..1.126 rows=21.00 loops=1)
        Buffers: shared hit=120
        ->  Nested Loop Left Join  (cost=0.44..7750.01 rows=462 width=1940) (actual time=0.084..1.090 rows=21.00 loops=1)
              Buffers: shared hit=110
              ->  Index Scan using idx_tickets_created_at_id on tickets t1_0  (cost=0.29..7737.52 rows=462 width=555) (actual time=0.046..1.022 rows=21.00 loops=1)
                    Filter: ((status)::text = 'RESOLVED'::text)
                    Rows Removed by Filter: 1599
                    Index Searches: 1
                    Buffers: shared hit=104
              ->  Memoize  (cost=0.15..0.27 rows=1 width=1393) (actual time=0.002..0.002 rows=1.00 loops=21)
                    Cache Key: t1_0.assignee_id
                    Cache Mode: logical
                    Hits: 18  Misses: 3  Evictions: 0  Overflows: 0  Memory Usage: 1kB
                    Buffers: shared hit=6
                    ->  Index Scan using users_pkey on users a1_0  (cost=0.14..0.26 rows=1 width=1393) (actual time=0.007..0.007 rows=1.00 loops=3)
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
Planning Time: 6.105 ms
Execution Time: 1.221 ms
```

It used `idx_tickets_created_at_id` and discarded 1,599 non-`RESOLVED` rows to find 21 matches (1.2 ms), because there is no index on `status`, so the rarer the status, the more rows this scan reads.
