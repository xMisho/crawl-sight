ALTER TABLE crawl_jobs ADD COLUMN original_schedule_id UUID;
UPDATE crawl_jobs SET original_schedule_id = schedule_id WHERE schedule_id IS NOT NULL;
CREATE INDEX crawl_jobs_regression_baseline ON crawl_jobs(original_schedule_id, finished_at DESC, id DESC)
    WHERE original_schedule_id IS NOT NULL AND state = 'COMPLETED';

CREATE TABLE audit_regressions (
    audit_id UUID PRIMARY KEY REFERENCES audit_reports(job_id) ON DELETE CASCADE,
    baseline_audit_id UUID,
    state TEXT NOT NULL DEFAULT 'PENDING'
        CHECK (state IN ('PENDING', 'PROCESSING', 'COMPLETED', 'NO_BASELINE', 'FAILED')),
    queued_at TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    claim_id UUID,
    claim_until TIMESTAMPTZ,
    new_count INTEGER,
    still_present_count INTEGER,
    resolved_count INTEGER,
    unverified_count INTEGER,
    confirmed_regression_count INTEGER,
    result_gzip BYTEA,
    failure_reason TEXT
);
CREATE INDEX audit_regressions_pending ON audit_regressions(queued_at, audit_id)
    WHERE state IN ('PENDING', 'PROCESSING');
