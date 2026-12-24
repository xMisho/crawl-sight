import { useEffect, useRef } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { jobsQuery } from '../api/jobs';

export function useHistoryFreshness(enabled: boolean) {
  const cache = useQueryClient();
  const { data } = useQuery({ ...jobsQuery, enabled });
  const previous = useRef<Set<string>>(new Set());

  useEffect(() => {
    if (!enabled || !data) return;
    const completed = new Set(data.filter((job) => job.state === 'COMPLETED').map((job) => job.id));
    const hasNewAudit = [...completed].some((id) => !previous.current.has(id));
    previous.current = completed;
    if (!hasNewAudit) return;
    void cache.invalidateQueries({ queryKey: ['history', 'websites'] });
    void cache.invalidateQueries({ queryKey: ['history', 'jobs'] });
    void cache.invalidateQueries({ queryKey: ['history', 'summary', 'websites'] });
  }, [cache, data, enabled]);
}
