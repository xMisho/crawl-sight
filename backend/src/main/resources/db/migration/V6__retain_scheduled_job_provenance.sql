ALTER TABLE crawl_jobs ADD COLUMN scheduled_job BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE crawl_jobs SET scheduled_job = TRUE WHERE schedule_id IS NOT NULL;
CREATE INDEX crawl_jobs_schedule_history ON crawl_jobs(schedule_id, submitted_at DESC, id DESC)
    WHERE schedule_id IS NOT NULL;
