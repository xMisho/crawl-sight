import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Database } from 'lucide-react';
import { Link, Outlet, useLocation, useMatches } from 'react-router-dom';
import { statusQuery } from '../../api/status';
import { useHistoryFreshness } from '../../hooks/useHistoryFreshness';
import { useTheme } from '../../hooks/useTheme';
import { NewCrawlDialog } from '../../features/crawls/NewCrawlDialog';
import { Header } from './Header';
import { MobileNav } from './MobileNav';
import { Sidebar } from './Sidebar';

export function AppShell() {
  const theme = useTheme();
  const [collapsed, setCollapsed] = useState(false);
  const [mobilePath, setMobilePath] = useState<string | null>(null);
  const [crawlOpen, setCrawlOpen] = useState(false);
  const location = useLocation();
  const matches = useMatches();
  const current = matches.at(-1)?.handle as { title: string; parent?: { path: string; title: string } } | undefined;
  const query = useQuery(statusQuery);
  useHistoryFreshness(query.data?.capabilities?.historicalAudits === true);
  const status = query.isPending ? 'Connecting' : query.isError || query.data?.status !== 'ok' ? 'Unavailable' : 'Connected';
  const storage = query.data?.capabilities?.storageMode === 'postgresql' ? 'PostgreSQL'
    : query.data?.capabilities?.storageMode === 'memory' ? 'Temporary (in memory)' : 'Storage unknown';

  return <div className="app-shell">
    <a className="skip-link" href="#workspace-content">Skip to content</a>
    <Header {...theme} postgres={query.data?.capabilities?.storageMode === 'postgresql'} collapsed={collapsed} toggleSidebar={() => setCollapsed(value => !value)}
      openNavigation={() => setMobilePath(location.key)} openCrawl={() => setCrawlOpen(true)} />
    <div className={`workspace ${collapsed ? 'workspace-collapsed' : ''}`}>
      <aside id="desktop-sidebar" className="desktop-sidebar">
        <Sidebar collapsed={collapsed} />
      </aside>
      <main id="workspace-content" className="workspace-main" tabIndex={-1}>
        <nav className="breadcrumbs" aria-label="Breadcrumb">
          <Link to="/">Workspace</Link>
          {current?.parent && <><span aria-hidden="true">/</span><Link to={current.parent.path}>{current.parent.title}</Link></>}
          <span aria-hidden="true">/</span><span aria-current="page">{current?.title}</span>
        </nav>
        <h1>{current?.title}</h1>
        <Outlet context={theme} />
      </main>
    </div>
    <footer className="app-footer">
      <Link to="/status" className={status === 'Connected' ? 'connection connected' : 'connection'}>
        <span className="connection-dot" aria-hidden="true" />{status}
      </Link>
      <span className="storage"><Database size={15} aria-hidden="true" />{storage}</span>
      <span className="app-version">v0.7.0</span>
    </footer>
    <MobileNav open={mobilePath === location.key} onClose={() => setMobilePath(null)} />
    <NewCrawlDialog open={crawlOpen} onClose={() => setCrawlOpen(false)} />
  </div>;
}
