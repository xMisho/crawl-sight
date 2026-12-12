package com.crawlsight.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CrawlJobRepository extends JpaRepository<StoredCrawlJob, UUID> {}
