CREATE TABLE websites (
    id UUID PRIMARY KEY,
    initial_origin TEXT NOT NULL UNIQUE
);

CREATE TABLE origins (
    id UUID PRIMARY KEY,
    website_id UUID NOT NULL REFERENCES websites(id),
    scheme TEXT NOT NULL CHECK (scheme IN ('http', 'https')),
    host TEXT NOT NULL,
    port INTEGER NOT NULL CHECK (port BETWEEN 1 AND 65535),
    UNIQUE (scheme, host, port)
);

CREATE INDEX origins_website_idx ON origins (website_id);

ALTER TABLE crawl_jobs ADD COLUMN origin_id UUID REFERENCES origins(id);
ALTER TABLE crawl_jobs ADD COLUMN max_pages INTEGER CHECK (max_pages > 0);
ALTER TABLE crawl_jobs ADD COLUMN delay_millis BIGINT CHECK (delay_millis >= 0);
ALTER TABLE crawl_jobs ADD COLUMN max_discovered INTEGER CHECK (max_discovered > 0);
ALTER TABLE crawl_jobs ADD COLUMN max_pending INTEGER CHECK (max_pending > 0);

CREATE INDEX crawl_jobs_origin_history_idx ON crawl_jobs (origin_id, submitted_at DESC, id);

CREATE TABLE audit_reports (
    job_id UUID PRIMARY KEY REFERENCES crawl_jobs(id) ON DELETE CASCADE,
    schema_version INTEGER NOT NULL CHECK (schema_version > 0),
    payload BYTEA NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 8388608)
);

ALTER TABLE crawl_jobs ADD COLUMN attempted_pages INTEGER NOT NULL DEFAULT 0;
ALTER TABLE crawl_jobs ADD COLUMN discovered_urls INTEGER NOT NULL DEFAULT 0;
ALTER TABLE crawl_jobs ADD COLUMN pending_urls INTEGER NOT NULL DEFAULT 0;
ALTER TABLE crawl_jobs ADD COLUMN robots_skipped INTEGER NOT NULL DEFAULT 0;
