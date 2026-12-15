import { NavLink, useMatch } from 'react-router-dom';
import { navigation } from './navigation';

export function Sidebar({ collapsed = false, onNavigate }: { collapsed?: boolean; onNavigate?: () => void }) {
  const report = useMatch('/reports/:jobId');
  return <nav aria-label="Workspace" className={`sidebar-nav ${collapsed ? 'collapsed' : ''}`}>
    {navigation.map(({ path, label, icon: Icon }) => <NavLink key={path} end={path === '/'} to={path}
      onClick={onNavigate} aria-label={label} title={collapsed ? label : undefined}
      className={({ isActive }) => `nav-link ${isActive || (report && path === '/crawls') ? 'nav-active' : ''}`}>
      <Icon size={19} aria-hidden="true" />
      {!collapsed && <span>{label}</span>}
    </NavLink>)}
  </nav>;
}
