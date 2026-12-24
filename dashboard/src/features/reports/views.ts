import { useLocation, useNavigate } from 'react-router-dom';

export const views = [
  'Findings',
  'Action Plan',
  'URL Explorer',
  'Sitemaps',
  'Architecture',
  'Professional Report',
  'Exports',
] as const;
type View = (typeof views)[number];

export function useReportView() {
  const { pathname, search, hash, state } = useLocation();
  const navigate = useNavigate();
  // Back and Forward restore the section in this document. A refresh or shared
  // link starts on Findings, with the existing URL filters and selection intact.
  const current = state?.documentStart === performance.timeOrigin ? state : null;
  const view = views.find((name) => name === current?.section) ?? 'Findings';
  const inspectUrl = typeof current?.inspectUrl === 'string' ? current.inspectUrl : undefined;
  function switchView(section: View, url?: string, rule?: string) {
    if (section === view && !url) return;
    void navigate(
      { pathname, search, hash },
      {
        state: { documentStart: performance.timeOrigin, section, inspectUrl: url, rule },
      },
    );
  }
  return {
    view,
    inspectUrl,
    switchView,
    selectedRule: typeof current?.rule === 'string' ? current.rule : undefined,
  };
}
