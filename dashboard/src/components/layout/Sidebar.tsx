import { useQuery } from '@tanstack/react-query';
import { LockKeyhole } from 'lucide-react';
import { Link, useLocation, useMatch } from 'react-router-dom';
import { statusQuery } from '../../api/status';
import { Tooltip } from '../ui';
import { navigation } from './navigation';

export function Sidebar({ collapsed = false, onNavigate }: { collapsed?: boolean; onNavigate?: () => void }) {
  const { data } = useQuery(statusQuery);
  const temporary = data?.capabilities?.storageMode === 'memory';
  const { pathname } = useLocation();
  const report = useMatch('/reports/:jobId');
  return (
    <nav aria-label="Workspace" className={`sidebar-nav ${collapsed ? 'collapsed' : ''}`}>
      {navigation.map(({ group, items, monitoring }) => {
        const locked = monitoring && data?.capabilities?.storageMode !== 'postgresql';
        if (locked && !temporary) return null;
        return (
          <div role="group" aria-label={group} className="nav-group" key={group}>
            {!collapsed && (
              <div className="group-label">
                {group}
                {locked && <span>PostgreSQL</span>}
              </div>
            )}
            {items.map(({ path, label, icon: Icon, history }) => {
              const active =
                pathname === path ||
                (path !== '/' && pathname.startsWith(path + '/')) ||
                (report && path === '/crawls');
              const restricted = locked || (history && temporary);
              const hint = restricted ? label + ' requires PostgreSQL' : label;
              const content = (
                <>
                  <Icon aria-hidden="true" />
                  {!collapsed && <span>{label}</span>}
                  {restricted && <LockKeyhole className="nav-lock" aria-hidden="true" />}
                </>
              );
              const classes = 'nav-link' + (active ? ' nav-active' : '');
              const item = locked ? (
                <button type="button" className={classes} aria-disabled="true" aria-label={hint}>
                  {content}
                </button>
              ) : (
                <Link
                  to={path}
                  onClick={onNavigate}
                  aria-label={label}
                  aria-current={active ? 'page' : undefined}
                  aria-description={restricted ? 'Requires PostgreSQL' : undefined}
                  className={classes}
                >
                  {content}
                </Link>
              );
              return (
                <Tooltip key={path} label={hint} enabled={!!restricted || collapsed}>
                  {item}
                </Tooltip>
              );
            })}
          </div>
        );
      })}
    </nav>
  );
}
