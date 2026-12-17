ALTER TABLE crawl_schedules DROP CONSTRAINT crawl_schedules_max_pages_check;
ALTER TABLE crawl_schedules ADD CHECK (max_pages BETWEEN 1 AND 1000);
