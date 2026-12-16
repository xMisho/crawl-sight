ALTER TABLE crawl_schedules ADD COLUMN admitted_through TIMESTAMPTZ;
CREATE TABLE schedule_notification_watermarks (
    schedule_id UUID NOT NULL REFERENCES crawl_schedules(id) ON DELETE CASCADE,
    code TEXT NOT NULL,
    occurrence TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (schedule_id, code)
);
INSERT INTO schedule_notification_watermarks
SELECT n.schedule_id, n.details->>'code', max(n.created_at)
FROM crawl_notifications n JOIN crawl_schedules s ON s.id = n.schedule_id
WHERE n.details ? 'code'
GROUP BY n.schedule_id, n.details->>'code';

ALTER TABLE crawl_jobs ADD COLUMN recovery_after TIMESTAMPTZ;
ALTER TABLE crawl_jobs ADD COLUMN recovery_attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE audit_regressions ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE audit_regressions ADD COLUMN evidence_unavailable TEXT;

CREATE INDEX crawl_jobs_active_origin ON crawl_jobs(origin_id) WHERE state IN ('QUEUED', 'RUNNING');

CREATE TABLE monitoring_limits (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    notification_days INTEGER NOT NULL DEFAULT 30 CHECK (notification_days > 0),
    notification_count INTEGER NOT NULL DEFAULT 10000 CHECK (notification_count > 0),
    notification_bytes BIGINT NOT NULL DEFAULT 33554432 CHECK (notification_bytes >= 65536),
    evidence_bytes BIGINT NOT NULL DEFAULT 268435456 CHECK (evidence_bytes > 0),
    compressed_bytes INTEGER NOT NULL DEFAULT 16777216 CHECK (compressed_bytes BETWEEN 1 AND 16777216),
    decompressed_bytes INTEGER NOT NULL DEFAULT 33554432 CHECK (decompressed_bytes BETWEEN 1 AND 33554432),
    analysis_attempts INTEGER NOT NULL DEFAULT 5 CHECK (analysis_attempts BETWEEN 1 AND 100)
);
INSERT INTO monitoring_limits DEFAULT VALUES;

ALTER TABLE crawl_notifications ADD COLUMN detail_bytes INTEGER NOT NULL DEFAULT 0;
UPDATE crawl_notifications SET detail_bytes = octet_length(details::text);

CREATE FUNCTION bound_notification_detail() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(3175942443111604);
    IF octet_length(NEW.details::text) > 8192 THEN
        NEW.details := jsonb_strip_nulls(jsonb_build_object(
            'evidencePath', NEW.details->'evidencePath', 'jobPath', NEW.details->'jobPath',
            'schedulePath', NEW.details->'schedulePath', 'code', NEW.details->'code',
            'reason', left(NEW.details->>'reason', 512), 'previewOmitted', TRUE));
    END IF;
    NEW.detail_bytes := octet_length(NEW.details::text);
    RETURN NEW;
END;
$$;

CREATE FUNCTION prune_crawl_notifications(at_time TIMESTAMPTZ) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(3175942443111604);
    DELETE FROM crawl_notifications n USING monitoring_limits limits
        WHERE n.created_at < at_time - make_interval(days => limits.notification_days);
    DELETE FROM crawl_notifications n USING (
        SELECT id, row_number() OVER (ORDER BY created_at DESC, id DESC) AS position,
            sum(detail_bytes + 256) OVER (ORDER BY created_at DESC, id DESC) AS bytes
        FROM crawl_notifications
    ) ranked, monitoring_limits limits
    WHERE n.id = ranked.id AND (ranked.position > limits.notification_count OR ranked.bytes > limits.notification_bytes);
END;
$$;

CREATE FUNCTION prune_inserted_notifications() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM prune_crawl_notifications((SELECT max(created_at) FROM inserted));
    RETURN NULL;
END;
$$;

CREATE TRIGGER crawl_notification_detail_limit BEFORE INSERT ON crawl_notifications
    FOR EACH ROW EXECUTE FUNCTION bound_notification_detail();
CREATE TRIGGER crawl_notification_retention AFTER INSERT ON crawl_notifications
    REFERENCING NEW TABLE AS inserted FOR EACH STATEMENT EXECUTE FUNCTION prune_inserted_notifications();
