import {
  Activity,
  Bell,
  CalendarClock,
  GitCompare,
  Globe,
  History,
  LayoutDashboard,
  ListChecks,
  Radio,
  ScanSearch,
  Settings,
  type LucideIcon,
} from 'lucide-react';

interface Destination {
  path: string;
  label: string;
  icon: LucideIcon;
  history?: boolean;
}

export const navigation: { group: string; monitoring?: boolean; items: Destination[] }[] = [
  {
    group: 'Workspace',
    items: [
      { path: '/', label: 'Overview', icon: LayoutDashboard },
      { path: '/websites', label: 'Websites', icon: Globe, history: true },
    ],
  },
  {
    group: 'Auditing',
    items: [
      { path: '/crawls', label: 'Crawl jobs', icon: ScanSearch },
      { path: '/history', label: 'Audit history', icon: History, history: true },
      { path: '/compare', label: 'Compare', icon: GitCompare },
    ],
  },
  {
    group: 'Monitoring',
    monitoring: true,
    items: [
      { path: '/schedules', label: 'Schedules', icon: CalendarClock },
      { path: '/monitoring', label: 'Monitoring', icon: Activity },
      { path: '/notifications', label: 'Notifications', icon: Bell },
    ],
  },
  {
    group: 'Configuration',
    items: [
      { path: '/rules', label: 'SEO rules', icon: ListChecks },
      { path: '/settings', label: 'Settings', icon: Settings },
      { path: '/status', label: 'Connection status', icon: Radio },
    ],
  },
];
