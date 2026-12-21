import type { ExportRequest } from './data';
import { generate } from './generate';

self.onmessage = async (event: MessageEvent<ExportRequest>) => {
  try {
    self.postMessage({ file: await generate(event.data) });
  } catch (error) {
    self.postMessage({ error: error instanceof Error ? error.message : 'Could not generate the export.' });
  }
};
