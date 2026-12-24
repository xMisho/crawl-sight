import { useOutletContext } from 'react-router-dom';
import { Button, Card } from '../../components/ui';
import type { useTheme } from '../../hooks/useTheme';
import { useCrawlLimits } from '../crawls/AdvancedSettings';
import { crawlLimits, pageLimit } from '../crawls/crawlForm';
import { StatusPage } from '../status/StatusPage';

export function SettingsPage() {
  const { theme, toggleTheme } = useOutletContext<ReturnType<typeof useTheme>>();
  const limits = useCrawlLimits();
  return (
    <>
      <Card className="report-section">
        <h2>Appearance</h2>
        <p>Current theme: {theme === 'dark' ? 'Dark' : 'Light'}</p>
        <Button onClick={toggleTheme}>Use {theme === 'dark' ? 'light' : 'dark'} theme</Button>
      </Card>
      <StatusPage showAddress />
      <Card className="report-section">
        <h2>Crawl limits</h2>
        <dl className="status-details">
          <div>
            <dt className="muted">Page budget per crawl</dt>
            <dd aria-live="polite">
              {limits.isFetching ? (
                'Loading…'
              ) : limits.isError ? (
                <>
                  Unavailable <Button onClick={() => void limits.refetch()}>Retry</Button>
                </>
              ) : limits.data ? (
                `${crawlLimits.maxPages.min}–${pageLimit(limits.data.maxPages)} pages`
              ) : (
                'Unavailable'
              )}
            </dd>
          </div>
          <div>
            <dt className="muted">Request delay</dt>
            <dd>
              {crawlLimits.delayMillis.min}–{crawlLimits.delayMillis.max} ms
            </dd>
          </div>
        </dl>
      </Card>
    </>
  );
}
