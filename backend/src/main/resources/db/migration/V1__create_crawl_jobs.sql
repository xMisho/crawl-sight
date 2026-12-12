CREATE TABLE crawl_jobs (
    id UUID PRIMARY KEY,
    destination TEXT NOT NULL,
    state VARCHAR(16) NOT NULL,
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE,
    finished_at TIMESTAMP WITH TIME ZONE,
    reason TEXT
);
