import { expect, it } from 'vitest';
import { build } from 'vite';

it('keeps native theme selection in production CSS variables', async () => {
  const result = await build({
    logLevel: 'silent',
    build: { write: false, rolldownOptions: { input: 'src/index.css' } },
  });
  const outputs = Array.isArray(result) ? result : [result];
  const stylesheet = outputs
    .flatMap((bundle) => ('output' in bundle ? bundle.output : []))
    .find((file) => file.type === 'asset' && file.fileName.endsWith('.css'));
  expect(stylesheet?.type === 'asset' && String(stylesheet.source)).toMatch(
    /--bookie-accent:\s*light-dark\(/
  );
});
