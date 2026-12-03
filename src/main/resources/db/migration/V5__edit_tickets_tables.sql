ALTER TABLE tickets
    DROP CONSTRAINT chk_tickets_status,
    DROP CONSTRAINT chk_tickets_ai_status;

UPDATE tickets SET ai_status = 'PENDING' WHERE ai_status = 'NOT_RUN';
UPDATE tickets SET ai_status = 'SUCCEEDED' WHERE ai_status = 'SUCCESSED';
UPDATE tickets SET status = 'ASSIGNED' WHERE status = 'IN_PROGRESS';

ALTER TABLE tickets
    ALTER COLUMN ai_status SET DEFAULT 'PENDING',
    ADD CONSTRAINT chk_tickets_status CHECK (status IN ('OPEN', 'ASSIGNED', 'RESOLVED', 'CLOSED')),
    ADD CONSTRAINT chk_tickets_ai_status CHECK (ai_status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    ADD COLUMN ai_suggested_priority VARCHAR(30) NULL,
    ADD COLUMN ai_suggested_category VARCHAR(30) NULL,
    ADD CONSTRAINT chk_tickets_ai_suggested_priority CHECK (ai_suggested_priority IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    ADD CONSTRAINT chk_tickets_ai_suggested_category CHECK (ai_suggested_category IN ('TECHNICAL', 'BILLING', 'ACCOUNT', 'BUG', 'FEATURE_REQUEST', 'OTHER'));

DROP INDEX idx_tickets_reporter_id;
DROP INDEX idx_tickets_assignee_id;

CREATE INDEX idx_tickets_reporter_created_at_id ON tickets (reporter_id, created_at DESC, id DESC);
CREATE INDEX idx_tickets_assignee_created_at_id ON tickets (assignee_id, created_at DESC, id DESC);