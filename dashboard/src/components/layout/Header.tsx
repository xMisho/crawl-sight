import { Menu, Moon, PanelLeft, Plus, ScanSearch, Sun } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Button } from '../ui';

interface HeaderProps {
  theme: 'dark' | 'light';
  toggleTheme: () => void;
  collapsed: boolean;
  toggleSidebar: () => void;
  openNavigation: () => void;
  openCrawl: () => void;
}

export function Header({ theme, toggleTheme, collapsed, toggleSidebar, openNavigation, openCrawl }: HeaderProps) {
  const themeLabel = theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme';
  return <header className="app-header">
    <Button variant="icon" className="mobile-toggle" aria-label="Open navigation" onClick={openNavigation}><Menu size={21} /></Button>
    <Link className="brand" to="/"><ScanSearch size={26} aria-hidden="true" />CrawlSight</Link>
    <div className="header-actions">
      <Button variant="icon" className="desktop-toggle" aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
        aria-expanded={!collapsed} aria-controls="desktop-sidebar" onClick={toggleSidebar}><PanelLeft size={20} /></Button>
      <Button variant="icon" aria-label={themeLabel} title={themeLabel} onClick={toggleTheme}>
        {theme === 'dark' ? <Sun size={20} /> : <Moon size={20} />}
      </Button>
      <Button variant="primary" onClick={openCrawl}><Plus size={18} aria-hidden="true" /> New crawl</Button>
    </div>
  </header>;
}
