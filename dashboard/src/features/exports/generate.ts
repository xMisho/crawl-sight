import { auditTables, comparisonTable, csv, limitError, maxBytes, type ExportRequest } from './data';
import { buildProfessionalReport } from '../reports/professional';

function json(value: unknown) {
  const blob = new Blob([JSON.stringify(value)], { type: 'application/json' });
  if (blob.size > maxBytes) throw Error(limitError);
  return blob;
}

export async function generate(input: ExportRequest): Promise<Blob> {
  if ('comparison' in input) return input.format === 'csv' ? csv(comparisonTable(input)) : json(input);
  const model = buildProfessionalReport(input.report, input.plan);
  if (input.format === 'pdf') return (await import('./pdf')).pdf(model, input);
  const tables = auditTables(input, model);
  if (input.format === 'xlsx') return (await import('./workbook')).workbook(tables);
  if (input.format === 'csv') return csv(tables[input.dataset]);
  // Serialize rows incrementally to bound fan-out from repeated source URLs.
  const prefix = JSON.stringify({
    exportVersion: 1,
    details: input.details,
    priority: input.priority || null,
    ...model,
    actions: model.actions
      .map((action, index) => ({ ...action, index }))
      .filter((action) => !input.priority || action.priority === input.priority),
    sections: model.sections
      .map((s) => ({
        name: s.name,
        rules: s.indexes
          .map((i) => model.actions[i])
          .filter((a) => !input.priority || a.priority === input.priority)
          .map((a) => a.rule),
      }))
      .filter((s) => s.rules.length),
  });
  const chunks = [prefix.slice(0, -1) + ',"tables":{'];
  const encoder = new TextEncoder();
  let bytes = encoder.encode(chunks[0]).length;
  for (const [name, table] of Object.entries(tables)) {
    const header =
      (chunks.length > 1 ? ',' : '') +
      JSON.stringify(name) +
      ':{"headers":' +
      JSON.stringify(table.headers) +
      ',"rows":[';
    chunks.push(header);
    bytes += encoder.encode(header).length + 2;
    table.rows.forEach((row, index) => {
      const line = (index ? ',' : '') + JSON.stringify(row);
      bytes += encoder.encode(line).length;
      if (bytes > maxBytes) throw Error(limitError);
      chunks.push(line);
    });
    chunks.push(']}');
  }
  chunks.push('}}');
  const blob = new Blob(chunks, { type: 'application/json' });
  if (blob.size > maxBytes) throw Error(limitError);
  return blob;
}
