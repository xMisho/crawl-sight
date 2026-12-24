import { lazy, Suspense } from 'react';
import { createBrowserRouter, Link, RouterProvider } from 'react-router-dom';
import { AppShell } from './components/layout/AppShell';
import { Card, EmptyState, Skeleton } from './components/ui';
import { CrawlJobsPage } from './features/crawls/CrawlJobsPage';
import { CrawlJobPage } from './features/crawls/CrawlJobPage';
import { StatusPage } from './features/status/StatusPage';

import { HistoryGate } from './features/history/HistoryGate';

import { OverviewPage } from './features/overview/OverviewPage';
import { RulesPage } from './features/rules/RulesPage';
import { SettingsPage } from './features/settings/SettingsPage';

const ReportPage = lazy(() =>
  import('./features/reports/ReportPage').then((module) => ({ default: module.ReportPage })),
);
const WebsitesPage = lazy(() =>
  import('./features/history/HistoryPages').then((module) => ({ default: module.WebsitesPage })),
);
const WebsiteDetailsPage = lazy(() =>
  import('./features/history/HistoryPages').then((module) => ({ default: module.WebsiteDetailsPage })),
);
const ComparePage = lazy(() =>
  import('./features/comparison/ComparePage').then((module) => ({ default: module.ComparePage })),
);

const SchedulesPage = lazy(() =>
  import('./features/schedules/SchedulesPage').then((module) => ({ default: module.SchedulesPage })),
);
const SchedulePage = lazy(() =>
  import('./features/schedules/SchedulesPage').then((module) => ({ default: module.SchedulePage })),
);
const MonitoringPage = lazy(() =>
  import('./features/monitoring/MonitoringPage').then((module) => ({ default: module.MonitoringPage })),
);
const RegressionPage = lazy(() =>
  import('./features/monitoring/MonitoringPage').then((module) => ({ default: module.RegressionPage })),
);
const NotificationsPage = lazy(() =>
  import('./features/monitoring/NotificationsPage').then((module) => ({ default: module.NotificationsPage })),
);

const router = createBrowserRouter(
  [
    {
      path: '/',
      element: <AppShell />,
      children: [
        {
          index: true,
          handle: { title: 'Overview', description: 'Review recent crawl activity and audit results.' },
          element: <OverviewPage />,
        },
        {
          path: 'websites',
          handle: { title: 'Websites', description: 'Browse saved sites and their latest audits.' },
          element: (
            <HistoryGate>
              <WebsitesPage />
            </HistoryGate>
          ),
        },
        {
          path: 'websites/:websiteId',
          handle: {
            title: 'Website details',
            description: 'Track changes in coverage and findings across audits.',
            parent: { path: '/websites', title: 'Websites' },
          },
          element: (
            <HistoryGate>
              <WebsiteDetailsPage />
            </HistoryGate>
          ),
        },
        {
          path: 'crawls',
          handle: { title: 'Crawl jobs', description: 'Follow active crawls and open completed reports.' },
          element: <CrawlJobsPage />,
        },
        {
          path: 'crawls/:jobId',
          handle: {
            title: 'Job details',
            description: 'Check crawl progress, limits and results.',
            parent: { path: '/crawls', title: 'Crawl jobs' },
          },
          element: <CrawlJobPage />,
        },
        {
          path: 'reports/:jobId',
          handle: { title: 'Audit report', parent: { path: '/crawls', title: 'Crawl jobs' } },
          element: <ReportPage />,
        },
        {
          path: 'history',
          handle: { title: 'Audit history', description: 'Explore previous audits by website.' },
          element: (
            <HistoryGate>
              <WebsitesPage history />
            </HistoryGate>
          ),
        },
        {
          path: 'schedules',
          handle: { title: 'Schedules', description: 'Manage recurring website audits.' },
          element: (
            <HistoryGate monitoring>
              <SchedulesPage />
            </HistoryGate>
          ),
        },
        {
          path: 'schedules/:scheduleId',
          handle: {
            title: 'Schedule details',
            description: 'Review settings and recent scheduled runs.',
            parent: { path: '/schedules', title: 'Schedules' },
          },
          element: (
            <HistoryGate monitoring>
              <SchedulePage />
            </HistoryGate>
          ),
        },
        {
          path: 'monitoring',
          handle: { title: 'Monitoring', description: 'Review changes detected between scheduled audits.' },
          element: (
            <HistoryGate monitoring>
              <MonitoringPage />
            </HistoryGate>
          ),
        },
        {
          path: 'monitoring/:auditId',
          handle: {
            title: 'Regression analysis',
            description: 'Inspect new findings and the evidence behind them.',
            parent: { path: '/monitoring', title: 'Monitoring' },
          },
          element: (
            <HistoryGate monitoring>
              <RegressionPage />
            </HistoryGate>
          ),
        },
        {
          path: 'notifications',
          handle: { title: 'Notifications', description: 'Review alerts from your monitored websites.' },
          element: (
            <HistoryGate monitoring>
              <NotificationsPage />
            </HistoryGate>
          ),
        },
        {
          path: 'compare',
          handle: { title: 'Compare', description: 'Compare two audits and verify which issues changed.' },
          element: <ComparePage />,
        },
        {
          path: 'rules',
          handle: { title: 'SEO rules', description: 'Explore the checks used to evaluate your website.' },
          element: <RulesPage />,
        },
        {
          path: 'settings',
          handle: { title: 'Settings', description: 'Manage your dashboard preferences.' },
          element: <SettingsPage />,
        },
        {
          path: 'status',
          handle: { title: 'Connection status', description: 'Check API availability and storage mode.' },
          element: <StatusPage />,
        },
        {
          path: '*',
          handle: { title: 'Page not found' },
          element: (
            <Card>
              <EmptyState>
                This dashboard address does not match a page.
                <Link className="text-link" to="/">
                  Return to overview
                </Link>
              </EmptyState>
            </Card>
          ),
        },
      ],
    },
  ],
  { basename: '/dashboard' },
);

export default function App() {
  return (
    <Suspense
      fallback={
        <Card>
          <Skeleton />
        </Card>
      }
    >
      <RouterProvider router={router} />
    </Suspense>
  );
}
