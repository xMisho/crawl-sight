import { AdvancedSettings, cleanScope, validAdvancedSettings } from '../crawls/AdvancedSettings';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { requestMessage } from '../../api/client';
import { jobQuery, jobsQuery, submitCrawl } from '../../api/jobs';
import { Button, Input, Modal } from '../../components/ui';
import { crawlLimits, validateCrawl } from './crawlForm';

const initial = {
  url: '',
  maxPages: String(crawlLimits.maxPages.initial),
  delayMillis: String(crawlLimits.delayMillis.initial),
};

export function NewCrawlDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [scope, setScope] = useState<Record<string, unknown>>({});
  const [fields, setFields] = useState(initial);
  const [errors, setErrors] = useState<Partial<typeof initial>>({});
  const navigate = useNavigate();
  const cache = useQueryClient();
  const mutation = useMutation({
    mutationFn: submitCrawl,
    onSuccess: job => {
      cache.setQueryData(jobQuery(job.id).queryKey, job);
      void cache.invalidateQueries({ queryKey: jobsQuery.queryKey });
      close();
      void navigate(`/crawls/${encodeURIComponent(job.id)}`);
    },
  });

  function close() {
    setScope({});
    setFields(initial);
    setErrors({});
    mutation.reset();
    onClose();
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!validAdvancedSettings(event.currentTarget)) return;
    if (mutation.isPending) return;
    const result = validateCrawl(fields);
    setErrors(result.errors ?? {});
    if (result.request) mutation.mutate({ ...result.request, scope: cleanScope(scope) });
    else {
      const firstError = Object.keys(result.errors)[0];
      event.currentTarget.querySelector<HTMLInputElement>(`[name="${firstError}"]`)?.focus();
    }
  }

  const controls = [
    { name: 'url', label: 'Website URL', type: 'url', placeholder: 'https://example.com/' },
    { name: 'maxPages', label: 'Maximum pages', type: 'number', ...crawlLimits.maxPages },
    { name: 'delayMillis', label: 'Request delay (ms)', type: 'number', ...crawlLimits.delayMillis },
  ] as const;

  return <Modal open={open} onClose={close} title="New crawl" busy={mutation.isPending}>
    <form className="crawl-form" onSubmit={submit} noValidate>
      <p className="muted">Enter the address of a website you’re authorized to crawl.</p>
      {controls.map(({ name, label, type, ...control }) => <div key={name}>
        <Input id={`crawl-${name}`} name={name} label={label} type={type}
          className={name === 'url' ? 'data-value' : undefined}
          placeholder={'placeholder' in control ? control.placeholder : undefined}
          min={'min' in control ? control.min : undefined} max={'max' in control ? control.max : undefined}
          required disabled={mutation.isPending} value={fields[name]}
          aria-invalid={!!errors[name]} aria-describedby={errors[name] ? `crawl-${name}-error` : undefined}
          onChange={event => {
            const value = event.target.value;
            setFields(previous => ({ ...previous, [name]: value }));
            if (errors[name]) setErrors(previous => ({ ...previous, [name]: undefined }));
            if (mutation.isError) mutation.reset();
          }} />
        {errors[name] && <p id={`crawl-${name}-error`} className="field-error" role="alert">{errors[name]}</p>}
      </div>)}
      <fieldset disabled={mutation.isPending}>
        <AdvancedSettings pages={fields.maxPages} delay={fields.delayMillis} scope={scope} update={setScope}
          select={maxPages => setFields(previous => ({ ...previous, maxPages }))} />
      </fieldset>
      {mutation.isError && <p className="field-error" role="alert">{requestMessage(mutation.error)}</p>}
      <div className="dialog-actions">
        <Button disabled={mutation.isPending} onClick={close}>Close</Button>
        <Button type="submit" variant="primary" disabled={mutation.isPending}>
          {mutation.isPending ? 'Submitting…' : 'Start crawl'}
        </Button>
      </div>
    </form>
  </Modal>;
}
