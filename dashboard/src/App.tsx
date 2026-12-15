import { LayoutDashboard } from 'lucide-react';
import { createBrowserRouter, Link, RouterProvider } from 'react-router-dom';
import { AppShell } from './components/layout/AppShell';
import { Card, EmptyState } from './components/ui';
import { CrawlJobsPage } from './features/crawls/CrawlJobsPage';
import { CrawlJobPage } from './features/crawls/CrawlJobPage';
import { ReportPage } from './features/reports/ReportPage';
import { StatusPage } from './features/status/StatusPage';

import { HistoryGate } from './features/history/HistoryGate';
import { WebsiteDetailsPage, WebsitesPage } from './features/history/HistoryPages';
import { ComparePage } from './features/comparison/ComparePage';

function ComingSoon({ message }: { message: string }) {
  return <Card><EmptyState icon={<LayoutDashboard />}>{message}</EmptyState></Card>;
}

const router = createBrowserRouter([{
  path: '/',
  element: <AppShell />,
  children: [
    { index: true, handle: { title: 'Overview' }, element: <ComingSoon message="Audit metrics and trends will appear here once crawl and history workflows are available." /> },
    { path: 'websites', handle: { title: 'Websites' }, element: <HistoryGate><WebsitesPage /></HistoryGate> },
    { path: 'websites/:websiteId', handle: { title: 'Website details', parent: { path: '/websites', title: 'Websites' } },
      element: <HistoryGate><WebsiteDetailsPage /></HistoryGate> },
    { path: 'crawls', handle: { title: 'Crawl jobs' }, element: <CrawlJobsPage /> },
    { path: 'crawls/:jobId', handle: { title: 'Job details', parent: { path: '/crawls', title: 'Crawl jobs' } },
      element: <CrawlJobPage /> },
    { path: 'reports/:jobId', handle: { title: 'Audit report', parent: { path: '/crawls', title: 'Crawl jobs' } },
      element: <ReportPage /> },
    { path: 'history', handle: { title: 'Audit history' }, element: <HistoryGate><WebsitesPage history /></HistoryGate> },
    { path: 'compare', handle: { title: 'Compare' }, element: <ComparePage /> },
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
