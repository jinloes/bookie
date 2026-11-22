import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const frontendDir = path.resolve(scriptDir, '..');
const specPath = path.resolve(frontendDir, '..', 'backend', 'build', 'openapi', 'openapi.json');
const outputDir = path.resolve(frontendDir, 'src', 'generated', 'api');
const generatorMain = path.resolve(
  frontendDir,
  'node_modules',
  '@openapitools',
  'openapi-generator-cli',
  'main.js'
);
const prettierBin = path.resolve(frontendDir, 'node_modules', 'prettier', 'bin', 'prettier.cjs');

if (!fs.existsSync(specPath)) {
  console.error(
    `Missing OpenAPI spec at ${specPath}. Export it first with:\n  cd backend && ./gradlew test --tests com.bookie.architecture.OpenApiSpecExportTest`
  );
  process.exit(1);
}

fs.rmSync(outputDir, { recursive: true, force: true });

execFileSync(
  process.execPath,
  [
    generatorMain,
    'generate',
    '-i',
    specPath,
    '-g',
    'typescript-fetch',
    '-o',
    outputDir,
    '--global-property',
    'apiDocs=false,modelDocs=false,apiTests=false,modelTests=false',
    '--additional-properties=typescriptThreePlus=true,supportsES6=true',
    '--type-mappings=date=string,DateTime=string',
  ],
  { cwd: frontendDir, stdio: 'inherit' }
);

fs.rmSync(path.join(outputDir, '.openapi-generator'), { recursive: true, force: true });
fs.rmSync(path.join(outputDir, '.openapi-generator-ignore'), { force: true });

execFileSync(
  process.execPath,
  [
    prettierBin,
    '--write',
    '--end-of-line',
    'lf',
    '--ignore-path',
    path.resolve(frontendDir, '..', '.gitignore'),
    outputDir,
  ],
  { cwd: frontendDir, stdio: 'inherit' }
);

function normalizeLfRecursively(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const fullPath = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      normalizeLfRecursively(fullPath);
    } else if (entry.isFile()) {
      const text = fs.readFileSync(fullPath, 'utf8');
      const normalized = text.replace(/\r\n/g, '\n');
      if (normalized !== text) {
        fs.writeFileSync(fullPath, normalized, 'utf8');
      }
    }
  }
}

normalizeLfRecursively(outputDir);
