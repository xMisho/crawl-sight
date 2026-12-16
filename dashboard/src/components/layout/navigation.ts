import { Activity, Bell, CalendarClock, GitCompare, Globe, History, LayoutDashboard, ListChecks, ScanSearch, Settings } from 'lucide-react';

export const navigation = [
  { path: '/', label: 'Overview', icon: LayoutDashboard },
  { path: '/websites', label: 'Websites', icon: Globe },
  { path: '/crawls', label: 'Crawl jobs', icon: ScanSearch },
  { path: '/history', label: 'Audit history', icon: History },
  { path: '/schedules', label: 'Schedules', icon: CalendarClock, postgres: true },
  { path: '/monitoring', label: 'Monitoring', icon: Activity, postgres: true },
  { path: '/notifications', label: 'Notifications', icon: Bell, postgres: true },
  { path: '/compare', label: 'Compare', icon: GitCompare },
  { path: '/rules', label: 'SEO rules', icon: ListChecks },
  { path: '/settings', label: 'Settings', icon: Settings },
  { path: '/status', label: 'Connection status', icon: Activity },
];
