CREATE TABLE crawl_notifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_key TEXT NOT NULL UNIQUE,
    type TEXT NOT NULL CHECK (type IN (
        'CONFIRMED_REGRESSION', 'JOB_FAILED', 'JOB_TIMED_OUT', 'DESTINATION_REJECTED', 'ADMISSION_BLOCKED'
    )),
    severity TEXT NOT NULL CHECK (severity IN ('INFO', 'LOW', 'MEDIUM', 'HIGH')),
    schedule_id UUID NOT NULL,
    job_id UUID,
    created_at TIMESTAMPTZ NOT NULL,
    read_at TIMESTAMPTZ,
    details JSONB NOT NULL
);

CREATE INDEX crawl_notifications_list ON crawl_notifications (created_at DESC, id DESC);
CREATE INDEX crawl_notifications_unread ON crawl_notifications (created_at DESC, id DESC) WHERE read_at IS NULL;

ALTER TABLE crawl_schedules ADD COLUMN blocked_since TIMESTAMPTZ;
ALTER TABLE crawl_schedules ADD COLUMN blocked_code TEXT;

CREATE FUNCTION notify_scheduled_job_failure() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.original_schedule_id IS NOT NULL AND NEW.state IN ('FAILED', 'TIMED_OUT')
        AND OLD.state IS DISTINCT FROM NEW.state THEN
        INSERT INTO crawl_notifications (event_key, type, severity, schedule_id, job_id, created_at, details)
        VALUES (
            'job:' || NEW.id,
            CASE WHEN NEW.state = 'TIMED_OUT' THEN 'JOB_TIMED_OUT' ELSE 'JOB_FAILED' END,
            'MEDIUM', NEW.original_schedule_id, NEW.id, NEW.finished_at,
            jsonb_build_object('destination', NEW.destination, 'reason', NEW.reason,
                               'jobPath', '/api/v1/jobs/' || NEW.id)
        ) ON CONFLICT (event_key) DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER crawl_job_failure_notification
    AFTER UPDATE OF state ON crawl_jobs
    FOR EACH ROW EXECUTE FUNCTION notify_scheduled_job_failure();
