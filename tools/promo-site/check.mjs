import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {createHash} from 'node:crypto';
import vm from 'node:vm';

const JS_BUDGET = 750000;
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const argument = process.argv.indexOf('--out-dir');
const output = path.resolve(argument >= 0 ? process.argv[argument + 1] : path.join(root, 'artifacts/site-performance/preview/after'));
const manifest = JSON.parse(await fs.readFile(path.join(output, '_site-version.json'), 'utf8'));
assert.equal(manifest.generator, 'Ciallo Reader static build');

let bytes = 0;
let references = 0;
let cssCode = '';

for (const [source, name] of Object.entries(manifest.assets)) {
  const code = await fs.readFile(path.join(output, 'assets', name), 'utf8');
  const hash = createHash('sha256').update(code).digest('hex').slice(0, 12);
  assert.equal(name, path.basename(source, path.extname(source)) + '.' + hash + path.extname(source));
  if (source.endsWith('.js')) {
    new vm.Script(code, {filename: name});
    bytes += Buffer.byteLength(code);
  } else if (source.endsWith('.css')) {
    cssCode = code;
  }
}

assert.equal(bytes, manifest.jsBytes);
assert.ok(bytes <= JS_BUDGET, `Published JavaScript must stay within ${JS_BUDGET} bytes`);

// Verify CSS url(...) references resolve inside the built site
const cssBase = new URL('assets/' + manifest.assets['site.css'], 'https://example.test/Ciallo-Reader/');
for (const match of cssCode.matchAll(/url\((["']?)([^)"']+)\1\)/g)) {
  const target = match[2];
  if (!target || /^(?:https?:|data:|#)/.test(target)) continue;
  const url = new URL(target, cssBase);
  const relative = decodeURIComponent(url.pathname.slice('/Ciallo-Reader/'.length));
  assert.ok(!relative.startsWith('..'), `CSS reference escapes site root: ${target}`);
  await fs.access(path.join(output, relative));
  references++;
}

for (const page of ['index.html', 'en/index.html']) {
  const html = await fs.readFile(path.join(output, page), 'utf8');
  const base = new URL(page, 'https://example.test/Ciallo-Reader/');
  assert.ok(html.includes('name="ciallo-site-version" content="' + manifest.version + '"'));
  const script = html.match(/<script\b[^>]+src="([^"]+)"/);
  assert.ok(script, 'Each language must load the versioned controller');
  assert.equal(new URL(script[1], base).pathname, '/Ciallo-Reader/assets/' + manifest.assets['site.js']);

  assert.doesNotMatch(html, /data-flow-worker/, 'The site must not reference legacy flow workers');
  const canvases = [...html.matchAll(/<canvas\b[^>]*>/g)].map((m) => m[0]);
  for (const c of canvases) {
    assert.match(c, /\baria-hidden="true"/, `Decorative WebGL canvas must declare aria-hidden="true": ${c}`);
  }

  const elements = [...html.matchAll(/<(?:img|script|link|video|source|a)\b[^>]*>/g)].map((m) => m[0]);
  const images = elements.filter((tag) => tag.startsWith('<img'));
  assert.equal(images.filter((tag) => tag.includes('fetchpriority="high"')).length, 1, `${page} must have exactly one fetchpriority="high" image`);
  for (const img of images) {
    assert.match(img, /\bwidth="\d+"/, `Image missing width in ${page}: ${img}`);
    assert.match(img, /\bheight="\d+"/, `Image missing height in ${page}: ${img}`);
  }

  const videos = elements.filter((tag) => tag.startsWith('<video'));
  assert.ok(videos.length > 0, `${page} should embed film/app clips`);
  for (const vid of videos) {
    assert.match(vid, /\bpreload="none"/, `Video must use preload="none": ${vid}`);
    assert.match(vid, /\bposter="[^"]+"/, `Video must declare poster: ${vid}`);
    assert.match(vid, /\bplaysinline\b/, `Video must declare playsinline: ${vid}`);
    assert.match(vid, /\bwidth="\d+"/, `Video missing width: ${vid}`);
    assert.match(vid, /\bheight="\d+"/, `Video missing height: ${vid}`);
    if (vid.includes('data-ambient')) {
      assert.match(vid, /\bmuted\b/, `Ambient video must declare muted: ${vid}`);
    }
  }

  const refTags = elements.filter((tag) => !tag.startsWith('<a') || tag.includes('data-film'));
  const urls = refTags.flatMap((tag) => [
    tag.match(/\b(?:src|href)="([^"]+)"/)?.[1],
    tag.match(/\bposter="([^"]+)"/)?.[1],
    ...(tag.match(/\bsrcset="([^"]+)"/)?.[1].split(',').map((s) => s.trim().split(/\s+/, 1)[0]) ?? []),
  ]);

  for (const target of urls) {
    if (!target || /^(?:https?:|data:|#)/.test(target)) continue;
    const url = new URL(target, base);
    const relative = decodeURIComponent(url.pathname.slice('/Ciallo-Reader/'.length));
    assert.ok(!relative.startsWith('..'), `Local references must stay in the site: ${target}`);
    await fs.access(path.join(output, relative));
    references++;
  }
}

console.log(JSON.stringify({version: manifest.version, jsBytes: bytes, localReferencesChecked: references, languages: 2}));
