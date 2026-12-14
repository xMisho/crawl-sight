CREATE INDEX crawl_jobs_retention_idx ON crawl_jobs (finished_at, id) WHERE finished_at IS NOT NULL;
