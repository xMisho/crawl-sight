import { useQuery } from '@tanstack/react-query';
import { unreadQuery } from '../../api/monitoring';
import {
  Bell,
  Database,
  Menu,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  Plus,
  ScanSearch,
  Sun,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { Button, Tooltip } from '../ui';
import { Breadcrumbs } from './PageHeader';

interface HeaderProps {
  mode?: 'postgresql' | 'memory';
  status: string;
  theme: 'dark' | 'light';
  toggleTheme: () => void;
  collapsed: boolean;
  toggleSidebar: () => void;
  openNavigation: () => void;
  openCrawl: () => void;
}

export function Header({
  mode,
  status,
  theme,
  toggleTheme,
  collapsed,
  toggleSidebar,
  openNavigation,
  openCrawl,
}: HeaderProps) {
  const postgres = mode === 'postgresql';
  const unread = useQuery({ ...unreadQuery, enabled: postgres });
  const themeLabel = theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme';
  const toggleLabel = collapsed ? 'Expand sidebar' : 'Collapse sidebar';
  const notifications = unread.data ? `Notifications, ${unread.data.unreadCount} unread` : 'Notifications';
  const storage = postgres ? 'PostgreSQL' : mode === 'memory' ? 'Temporary' : 'Storage unknown';
  const hint = mode === 'memory' ? 'Jobs and reports are cleared on restart' : storage;
  return (
    <header className="app-header">
      <Button
        variant="icon"
        className="mobile-toggle"
        aria-label="Open navigation"
        aria-haspopup="dialog"
        onClick={openNavigation}
      >
        <Menu />
      </Button>
      <Link className="brand" to="/" aria-label="CrawlSight">
        <ScanSearch aria-hidden="true" />
        <span>CrawlSight</span>
      </Link>
      <div className="desktop-toggle">
        <Tooltip label={toggleLabel}>
          <Button
            variant="icon"
            aria-label={toggleLabel}
            aria-expanded={!collapsed}
            aria-controls="desktop-sidebar"
            onClick={toggleSidebar}
          >
            {collapsed ? <PanelLeftOpen /> : <PanelLeftClose />}
          </Button>
        </Tooltip>
      </div>
      <Breadcrumbs />
      <div className="header-actions">
        <Tooltip label={status + ' · ' + hint}>
          <Link to="/status" className="storage" aria-label={status + ' · ' + storage}>
            <span className="connection-dot" data-status={status} />
            <Database aria-hidden="true" />
            <span>{storage}</span>
          </Link>
        </Tooltip>
        {postgres && (
          <Tooltip label={notifications}>
            <Link
              className="button button-icon notification-bell"
              to="/notifications"
              aria-label={notifications}
            >
              <Bell aria-hidden="true" />
              {!!unread.data?.unreadCount && (
                <span className="notification-count" aria-hidden="true">
                  {unread.data.unreadCount > 99 ? '99+' : unread.data.unreadCount}
                </span>
              )}
            </Link>
          </Tooltip>
        )}
        <Tooltip label={themeLabel}>
          <Button variant="icon" aria-label={themeLabel} onClick={toggleTheme}>
            {theme === 'dark' ? <Sun /> : <Moon />}
          </Button>
        </Tooltip>
        <Button variant="primary" onClick={openCrawl}>
          <Plus aria-hidden="true" /> New crawl
        </Button>
      </div>
    </header>
  );
}
