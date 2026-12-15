import { useQuery } from '@tanstack/react-query';
import { Database, LayoutDashboard } from 'lucide-react';
import { createBrowserRouter, Link, RouterProvider } from 'react-router-dom';
import { statusQuery } from './api/status';
import { AppShell } from './components/layout/AppShell';
import { Card, EmptyState, ErrorState, Skeleton } from './components/ui';
import { StatusPage } from './features/status/StatusPage';

function ComingSoon({ message, historical = false }: { message: string; historical?: boolean }) {
  const query = useQuery({ ...statusQuery, enabled: historical });
  if (historical) {
    if (query.isPending) return <Skeleton />;
    if (query.isError) return <ErrorState message={query.error.message} busy={query.isFetching} retry={() => void query.refetch()} />;
    if (query.data?.status !== 'ok' || query.data?.capabilities?.historicalAudits !== true) {
      return <Card><EmptyState title="History unavailable" icon={<Database />}>
        {query.data?.status !== 'ok' ? 'The backend is unavailable.'
          : query.data.capabilities?.storageMode === 'memory' ? 'Saved audits require PostgreSQL mode.'
          : 'This server did not advertise historical audit support.'}
        <Link className="text-link" to="/status">Check connection status</Link>
      </EmptyState></Card>;
    }
  }
  return <Card><EmptyState icon={<LayoutDashboard />}>{message}</EmptyState></Card>;
}

const router = createBrowserRouter([{
  path: '/',
  element: <AppShell />,
  children: [
    { index: true, handle: { title: 'Overview' }, element: <ComingSoon message="Audit metrics and trends will appear here once crawl and history workflows are available." /> },
    { path: 'websites', handle: { title: 'Websites' }, element: <ComingSoon historical message="Audited websites will be available in the history phase." /> },
    { path: 'websites/:websiteId', handle: { title: 'Website details', parent: { path: '/websites', title: 'Websites' } },
      element: <ComingSoon historical message="Website details will be available in the history phase." /> },
    { path: 'crawls', handle: { title: 'Crawl jobs' }, element: <ComingSoon message="Crawl submission and monitoring will be available in Phase 3." /> },
    { path: 'crawls/:jobId', handle: { title: 'Job details', parent: { path: '/crawls', title: 'Crawl jobs' } },
      element: <ComingSoon message="Live job details will be available in Phase 3." /> },
    { path: 'reports/:jobId', handle: { title: 'Audit report', parent: { path: '/crawls', title: 'Crawl jobs' } },
      element: <ComingSoon message="Findings, evidence, and crawl coverage will be available in the audit investigation phase." /> },
    { path: 'history', handle: { title: 'Audit history' }, element: <ComingSoon historical message="Saved audit history will be available in the history phase." /> },
    { path: 'compare', handle: { title: 'Compare' }, element: <ComingSoon message="Report comparison will be available in an upcoming phase." /> },
    { path: 'rules', handle: { title: 'SEO rules' }, element: <ComingSoon message="The SEO rule catalogue will be available in an upcoming phase." /> },
    { path: 'settings', handle: { title: 'Settings' }, element: <Card>
      <p>Use the theme switcher in the header to change your appearance.</p>
      <Link className="text-link" to="/status">View server and storage details</Link>
    </Card> },
    { path: 'status', handle: { title: 'Connection status' }, element: <StatusPage /> },
    { path: '*', handle: { title: 'Page not found' }, element: <Card><EmptyState>
      This dashboard address does not match a page.
      <Link className="text-link" to="/">Return to overview</Link>
    </EmptyState></Card> },
  ],
}], { basename: '/dashboard' });

export default function App() {
  return <RouterProvider router={router} />;
}
