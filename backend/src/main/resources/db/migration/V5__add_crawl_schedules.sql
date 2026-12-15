CREATE TABLE crawl_schedules (
    id UUID PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    destination VARCHAR(4096) NOT NULL,
    max_pages INTEGER NOT NULL CHECK (max_pages BETWEEN 1 AND 50),
    delay_millis BIGINT NOT NULL CHECK (delay_millis BETWEEN 100 AND 10000),
    recurrence VARCHAR(6) NOT NULL CHECK (recurrence IN ('DAILY', 'WEEKLY', 'CUSTOM')),
    interval_seconds INTEGER NOT NULL CHECK (
        (recurrence = 'DAILY' AND interval_seconds = 86400)
        OR (recurrence = 'WEEKLY' AND interval_seconds = 604800)
        OR (recurrence = 'CUSTOM' AND interval_seconds BETWEEN 900 AND 2592000)
    ),
    created_at TIMESTAMPTZ NOT NULL,
    next_run_at TIMESTAMPTZ NOT NULL,
    last_run_at TIMESTAMPTZ,
    last_job_id UUID,
    retry_after TIMESTAMPTZ,
    last_error TEXT
);

CREATE INDEX crawl_schedules_due ON crawl_schedules (next_run_at, id) WHERE enabled;

ALTER TABLE crawl_jobs ADD COLUMN schedule_id UUID REFERENCES crawl_schedules(id) ON DELETE SET NULL;
CREATE UNIQUE INDEX crawl_jobs_active_schedule ON crawl_jobs(schedule_id)
    WHERE schedule_id IS NOT NULL AND state IN ('QUEUED', 'RUNNING');
