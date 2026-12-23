import { useQuery } from '@tanstack/react-query';
import { unreadQuery } from '../../api/monitoring';
import { Bell, Menu, Moon, PanelLeft, Plus, ScanSearch, Sun } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Button, Tooltip } from '../ui';

interface HeaderProps {
  postgres: boolean;
  theme: 'dark' | 'light';
  toggleTheme: () => void;
  collapsed: boolean;
  toggleSidebar: () => void;
  openNavigation: () => void;
  openCrawl: () => void;
}

export function Header({ postgres, theme, toggleTheme, collapsed, toggleSidebar, openNavigation, openCrawl }: HeaderProps) {
  const unread = useQuery({ ...unreadQuery, enabled: postgres });
  const themeLabel = theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme';
  return <header className="app-header">
    <Button variant="icon" className="mobile-toggle" aria-label="Open navigation" onClick={openNavigation}><Menu size={21} /></Button>
    <Link className="brand" to="/"><ScanSearch size={26} aria-hidden="true" />CrawlSight</Link>
    <div className="header-actions">
      {postgres && <Link className="button button-icon notification-bell" to="/notifications"
        aria-label={unread.data ? `Notifications, ${unread.data.unreadCount} unread` : 'Notifications'}>
        <Bell size={20} aria-hidden="true" />
        {!!unread.data?.unreadCount && <span className="notification-count" aria-hidden="true">{unread.data.unreadCount > 99 ? '99+' : unread.data.unreadCount}</span>}
      </Link>}
      <Button variant="icon" className="desktop-toggle" aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
        aria-expanded={!collapsed} aria-controls="desktop-sidebar" onClick={toggleSidebar}><PanelLeft size={20} /></Button>
      <Tooltip label={themeLabel}><Button variant="icon" aria-label={themeLabel} onClick={toggleTheme}>
        {theme === 'dark' ? <Sun size={20} /> : <Moon size={20} />}
      </Button></Tooltip>
      <Button variant="primary" onClick={openCrawl}><Plus size={18} aria-hidden="true" /> New crawl</Button>
    </div>
  </header>;
}
