import { version } from '../../../package.json';
import { useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { PageHeader } from './PageHeader';
import { Outlet, useLocation } from 'react-router-dom';
import { statusQuery } from '../../api/status';
import { useHistoryFreshness } from '../../hooks/useHistoryFreshness';
import { useTheme } from '../../hooks/useTheme';
import { NewCrawlDialog } from '../../features/crawls/NewCrawlDialog';
import { Header } from './Header';
import { MobileNav } from './MobileNav';
import { Sidebar } from './Sidebar';

const sidebarKey = 'crawlsight.sidebar.collapsed';

function readCollapsed() {
  try {
    return localStorage.getItem(sidebarKey) === 'true';
  } catch {
    return false;
  }
}

export function AppShell() {
  const theme = useTheme();
  const [collapsed, setCollapsed] = useState(readCollapsed);
  const [mobileOpen, setMobileOpen] = useState(false);
  const [crawlOpen, setCrawlOpen] = useState(false);
  const location = useLocation();
  const main = useRef<HTMLElement>(null);
  const previous = useRef(location.pathname);
  useEffect(() => {
    if (previous.current !== location.pathname) {
      previous.current = location.pathname;
      setMobileOpen(false);
      main.current?.focus({ preventScroll: true });
      window.scrollTo(0, 0);
    }
  }, [location.pathname]);
  useEffect(() => {
    const desktop = window.matchMedia('(min-width: 801px)');
    const close = () => {
      // A queued resize event must not close a drawer just opened on mobile.
      if (desktop.matches) setMobileOpen(false);
    };
    desktop.addEventListener('change', close);
    return () => desktop.removeEventListener('change', close);
  }, []);
  useEffect(() => {
    try {
      localStorage.setItem(sidebarKey, String(collapsed));
    } catch {
      /* Storage can be unavailable in private browsing. */
    }
  }, [collapsed]);
  const query = useQuery(statusQuery);
  useHistoryFreshness(query.data?.capabilities?.historicalAudits === true);
  const status = query.isPending
    ? 'Connecting'
    : query.isError || query.data?.status !== 'ok'
      ? 'Unavailable'
      : 'Connected';
  return (
    <div className="app-shell" data-collapsed={collapsed}>
      <a className="skip-link" href="#workspace-content">
        Skip to content
      </a>
      <Header
        {...theme}
        mode={query.data?.capabilities?.storageMode}
        status={status}
        collapsed={collapsed}
        toggleSidebar={() => setCollapsed((value) => !value)}
        openNavigation={() => setMobileOpen(true)}
        openCrawl={() => setCrawlOpen(true)}
      />
      <div className="workspace">
        <aside id="desktop-sidebar" className="desktop-sidebar">
          <Sidebar collapsed={collapsed} />
          {!collapsed && <span className="app-version">CrawlSight v{version}</span>}
        </aside>
        <main ref={main} id="workspace-content" className="workspace-main" tabIndex={-1}>
          <PageHeader />
          <Outlet context={{ ...theme, openCrawl: () => setCrawlOpen(true) }} />
        </main>
      </div>
      <MobileNav open={mobileOpen} onClose={() => setMobileOpen(false)} />
      <NewCrawlDialog open={crawlOpen} onClose={() => setCrawlOpen(false)} />
    </div>
  );
}
