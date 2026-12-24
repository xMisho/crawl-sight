import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { rulesQuery } from '../../api/rules';
import { Card, EmptyState, ErrorState, Input, Skeleton } from '../../components/ui';
import { categoryLabel } from '../reports/guidance';
import { recommendation, ruleDescription, ruleLabel } from '../reports/guidance';

export function RulesPage() {
  const query = useQuery(rulesQuery);
  const [search, setSearch] = useState('');
  if (query.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  if (query.isError)
    return (
      <ErrorState message={query.error.message} busy={query.isFetching} retry={() => void query.refetch()} />
    );
  const terms = search.trim().toLowerCase();
  const rules = query.data.filter(({ id, category }) =>
    [id, ruleLabel(id), categoryLabel(category), ruleDescription(id)].join(' ').toLowerCase().includes(terms),
  );

  return (
    <>
      <Card className="report-section">
        <p>{query.data.length} registered SEO rules</p>
        <Input label="Search SEO rules" value={search} onChange={(event) => setSearch(event.target.value)} />
      </Card>
      {rules.length ? (
        <div className="website-grid">
          {rules.map(({ id, category }) => (
            <Card key={id} className="report-section rule-card">
              <div>
                <p className="muted">{categoryLabel(category)}</p>
                <h2>{ruleLabel(id)}</h2>
              </div>
              <p>{ruleDescription(id)}</p>
              <div>
                <h3>Recommended action</h3>
                <p>{recommendation(id, false)}</p>
              </div>
            </Card>
          ))}
        </div>
      ) : (
        <Card>
          <EmptyState title="No matching rules">Try another rule name or category.</EmptyState>
        </Card>
      )}
    </>
  );
}
