CREATE INDEX crawl_jobs_recent_idx ON crawl_jobs (submitted_at DESC, id DESC);
CREATE INDEX crawl_jobs_interrupted_idx ON crawl_jobs (state) WHERE state IN ('QUEUED', 'RUNNING');
