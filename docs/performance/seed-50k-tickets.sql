-- Local database only. Run after the dev-profile TicketSeeder has created
-- customer1..5@example.com and agent1..3@example.com.
-- Remove with: DELETE FROM tickets WHERE title LIKE 'Perf ticket %';

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM tickets WHERE title LIKE 'Perf ticket %') THEN
        RAISE NOTICE 'Perf tickets already exist, skipping';
        RETURN;
    END IF;

    WITH customers AS (
        SELECT array_agg(id ORDER BY email) AS ids
        FROM users WHERE email ~ '^customer[1-5]@example\.com$'
    ), agents AS (
        SELECT array_agg(id ORDER BY email) AS ids
        FROM users WHERE email ~ '^agent[1-3]@example\.com$'
    ), rows AS (
        SELECT n,
               CASE
                   WHEN n % 100 = 0 THEN 'RESOLVED'
                   WHEN n % 3 = 0 THEN 'OPEN'
                   WHEN n % 3 = 1 THEN 'ASSIGNED'
                   ELSE 'CLOSED'
               END AS status
        FROM generate_series(1, 50000) AS n
    )
    INSERT INTO tickets (title, description, reporter_id, assignee_id, status, priority, category,
                         ai_status, created_at, updated_at)
    SELECT 'Perf ticket ' || r.n,
           'Generated ticket ' || r.n || ' for query plan checks. ' || repeat('Lorem ipsum dolor sit amet. ', 8),
           c.ids[1 + r.n % 5],
           CASE WHEN r.status = 'OPEN' THEN NULL ELSE a.ids[1 + (r.n / 3) % 3] END,
           r.status,
           (ARRAY['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'])[1 + r.n % 4],
           (ARRAY['TECHNICAL', 'BILLING', 'ACCOUNT', 'BUG', 'FEATURE_REQUEST', 'OTHER'])[1 + r.n % 6],
           'PENDING',
           now() - r.n * interval '10 minutes',
           now() - r.n * interval '10 minutes'
    FROM rows r, customers c, agents a;
END $$;

ANALYZE tickets;
