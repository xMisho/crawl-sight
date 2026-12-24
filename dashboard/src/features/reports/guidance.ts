import registry from './recommendations.json';

export function guidance(rule: string) {
  return Object.hasOwn(registry, rule) ? registry[rule as keyof typeof registry] : undefined;
}

export function ruleLabel(rule: string) {
  return guidance(rule)?.label ?? rule.replaceAll('_', ' ').toLowerCase();
}

export function recommendation(rule: string, unverified: boolean) {
  if (unverified)
    return 'Check why the target was outside the observed coverage, then run an audit that can inspect it.';
  return (
    guidance(rule)?.action ?? 'Review the recorded evidence for this check and recrawl after making a change.'
  );
}

export function ruleDescription(rule: string) {
  return guidance(rule)?.explanation ?? 'This check is registered in the server’s SEO audit engine.';
}

export const categoryLabel = (value: string) =>
  ({ ON_PAGE: 'On-page SEO', INTERNAL_LINKS: 'Internal links', INTERNATIONAL_SEO: 'International SEO' })[
    value
  ] ?? value.replaceAll('_', ' ');
