import { ChevronRight } from 'lucide-react';
import { Link, useLocation, useMatch, useMatches } from 'react-router-dom';
import { useReportView } from '../../features/reports/views';

interface PageInfo {
  title: string;
  description?: string;
  parent?: { path: string; title: string };
}

function usePageInfo() {
  return useMatches().at(-1)?.handle as PageInfo;
}

export function Breadcrumbs() {
  const { title, parent } = usePageInfo();
  const report = useMatch('/reports/:jobId');
  const { view } = useReportView();
  const { pathname, search } = useLocation();
  return (
    <nav className="breadcrumbs" aria-label="Breadcrumb">
      <Link to="/">Workspace</Link>
      {parent && (
        <>
          <ChevronRight aria-hidden="true" />
          <Link to={parent.path}>{parent.title}</Link>
        </>
      )}
      <ChevronRight aria-hidden="true" />
      {report && (
        <>
          <Link to={{ pathname, search }}>{title}</Link>
          <ChevronRight aria-hidden="true" />
        </>
      )}
      <span aria-current="page">{report ? view : title}</span>
    </nav>
  );
}

export function PageHeader() {
  const { title, description } = usePageInfo();
  return (
    <div className="page-heading">
      <h1>{title}</h1>
      {description && <p className="muted">{description}</p>}
    </div>
  );
}
