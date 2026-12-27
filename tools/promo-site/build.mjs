import { build, transform } from 'esbuild';
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';

const JS_BUDGET = 750000;
const toolsDir = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(toolsDir, '../..');
const source = path.join(root, 'docs/promo-site');
const argument = process.argv.indexOf('--out-dir');
const output = path.resolve(argument >= 0 ? process.argv[argument + 1] : path.join(root, 'artifacts/site-performance/preview/after'));
const allowed = process.env.RUNNER_TEMP ? path.resolve(process.env.RUNNER_TEMP) : path.join(root, 'artifacts');
const relative = path.relative(allowed, output);
if (!relative || relative.startsWith('..') || path.isAbsolute(relative)) {
  throw Error('Build output must be inside the temporary artifact directory');
}

const marker = path.join(output, '_site-version.json');
try {
  const existing = JSON.parse(await fs.readFile(marker, 'utf8'));
  if (existing.generator !== 'Ciallo Reader static build') throw Error('Output is not an owned build directory');
  await fs.rm(output, { recursive: true, force: true });
} catch (error) {
  if (error.code !== 'ENOENT') throw error;
  if (await fs.stat(output).catch(() => null)) throw Error('Refusing to replace an unmarked directory');
}

const srcSubdir = path.join(source, 'src');
await fs.cp(source, output, {
  recursive: true,
  filter: (src) => src !== srcSubdir && !src.startsWith(srcSubdir + path.sep),
});
await fs.mkdir(path.join(output, 'assets'), { recursive: true });

const assets = {};
let jsBytes = 0;

// 1. Minify & fingerprint CSS
{
  const input = await fs.readFile(path.join(source, 'site.css'), 'utf8');
  const result = await transform(input, {
    loader: 'css',
    minify: true,
    target: ['chrome109', 'safari15', 'firefox115'],
    legalComments: 'none',
    charset: 'utf8',
  });
  const code = result.code.replace(/url\((["']?)\.\/(fonts|media)\//g, 'url($1../$2/');
  const hash = createHash('sha256').update(code).digest('hex').slice(0, 12);
  const name = `site.${hash}.css`;
  await fs.writeFile(path.join(output, 'assets', name), code);
  assets['site.css'] = name;
}

// 2. Bundle Three.js + GLSL dimensional engine + interactions via esbuild
{
  const entry = path.join(source, 'src', 'main.js');
  const hasModularEntry = await fs.stat(entry).then(() => true).catch(() => false);
  let code = '';
  if (hasModularEntry) {
    const built = await build({
      entryPoints: [entry],
      bundle: true,
      minify: true,
      format: 'iife',
      target: 'es2020',
      legalComments: 'none',
      charset: 'utf8',
      write: false,
      nodePaths: [path.join(toolsDir, 'node_modules')],
    });
    code = built.outputFiles[0].text;
    if (!process.env.CI) {
      await fs.writeFile(path.join(source, 'site.js'), code);
    }
  } else {
    const input = await fs.readFile(path.join(source, 'site.js'), 'utf8');
    const result = await transform(input, {
      loader: 'js',
      minify: true,
      target: 'es2020',
      legalComments: 'none',
      charset: 'utf8',
    });
    code = result.code;
  }
  const hash = createHash('sha256').update(code).digest('hex').slice(0, 12);
  const name = `site.${hash}.js`;
  await fs.writeFile(path.join(output, 'assets', name), code);
  assets['site.js'] = name;
  jsBytes = Buffer.byteLength(code);
}

if (jsBytes > JS_BUDGET) {
  throw Error(`Published JavaScript (${jsBytes} B) exceeds the ${JS_BUDGET} B budget`);
}

async function listFilesRecursive(dir, prefix) {
  const entries = await fs.readdir(dir, { withFileTypes: true }).catch(() => []);
  const out = [];
  for (const entry of entries) {
    const rel = `${prefix}/${entry.name}`;
    if (entry.isDirectory()) {
      out.push(...(await listFilesRecursive(path.join(dir, entry.name), rel)));
    } else if (entry.isFile()) {
      out.push(rel);
    }
  }
  return out.sort();
}

const contentHash = createHash('sha256').update(JSON.stringify(assets));
const hashedInputs = [
  'index.html',
  'en/index.html',
  ...(await listFilesRecursive(path.join(source, 'media'), 'media')),
  ...(await listFilesRecursive(path.join(source, 'fonts'), 'fonts')),
];
for (const file of hashedInputs) {
  contentHash.update(file).update(await fs.readFile(path.join(source, file)));
}
const version = contentHash.digest('hex').slice(0, 16);

for (const file of ['index.html', 'en/index.html']) {
  let html = await fs.readFile(path.join(source, file), 'utf8');
  const prefix = file.startsWith('en/') ? '../' : './';
  for (const name of ['site.css', 'site.js']) {
    html = html.replace(`"${prefix}${name}"`, `"${prefix}assets/${assets[name]}"`);
  }
  html = html.replace('<meta charset="utf-8">', '<meta charset="utf-8">\n  <meta name="ciallo-site-version" content="' + version + '">');
  await fs.writeFile(path.join(output, file), html);
}

await fs.writeFile(path.join(output, '.nojekyll'), '');
await fs.writeFile(marker, JSON.stringify({ generator: 'Ciallo Reader static build', version, commit: process.env.GITHUB_SHA || null, assets, jsBytes }, null, 2));
console.log(JSON.stringify({ output, version, jsBytes, assets }));
