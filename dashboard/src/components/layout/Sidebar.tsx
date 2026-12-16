import { useQuery } from '@tanstack/react-query';
import { statusQuery } from '../../api/status';
import { NavLink, useMatch } from 'react-router-dom';
import { navigation } from './navigation';

export function Sidebar({ collapsed = false, onNavigate }: { collapsed?: boolean; onNavigate?: () => void }) {
  const postgres = useQuery(statusQuery).data?.capabilities?.storageMode === 'postgresql';
  const report = useMatch('/reports/:jobId');
  return <nav aria-label="Workspace" className={`sidebar-nav ${collapsed ? 'collapsed' : ''}`}>
    {navigation.filter(item => !item.postgres || postgres).map(({ path, label, icon: Icon }) => <NavLink key={path} end={path === '/'} to={path}
      onClick={onNavigate} aria-label={label} title={collapsed ? label : undefined}
      className={({ isActive }) => `nav-link ${isActive || (report && path === '/crawls') ? 'nav-active' : ''}`}>
      <Icon size={19} aria-hidden="true" />
      {!collapsed && <span>{label}</span>}
    </NavLink>)}
  </nav>;
}
