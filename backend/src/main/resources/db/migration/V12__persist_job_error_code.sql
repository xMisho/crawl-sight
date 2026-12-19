ALTER TABLE crawl_jobs ADD COLUMN error_code TEXT;

CREATE OR REPLACE FUNCTION notify_scheduled_job_failure() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.original_schedule_id IS NOT NULL AND NEW.state IN ('FAILED', 'TIMED_OUT')
        AND OLD.state IS DISTINCT FROM NEW.state THEN
        INSERT INTO crawl_notifications (event_key, type, severity, schedule_id, job_id, created_at, details)
        VALUES (
            'job:' || NEW.id,
            CASE WHEN NEW.state = 'TIMED_OUT' THEN 'JOB_TIMED_OUT' ELSE 'JOB_FAILED' END,
            'MEDIUM', NEW.original_schedule_id, NEW.id, NEW.finished_at,
            jsonb_build_object('destination', NEW.destination, 'reason', NEW.reason, 'errorCode', NEW.error_code,
                               'jobPath', '/api/v1/jobs/' || NEW.id)
        ) ON CONFLICT (event_key) DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;
