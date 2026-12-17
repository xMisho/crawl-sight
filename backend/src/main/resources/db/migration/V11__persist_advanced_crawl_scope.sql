ALTER TABLE crawl_schedules ADD COLUMN crawl_scope JSONB NOT NULL DEFAULT '{}'::jsonb;
ALTER TABLE crawl_jobs ADD COLUMN crawl_scope JSONB NOT NULL DEFAULT '{}'::jsonb;
