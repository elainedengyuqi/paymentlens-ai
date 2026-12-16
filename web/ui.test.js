'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const html = fs.readFileSync('web/index.html', 'utf8');

assert.match(html, /<script src="\/report\.js"><\/script>/);
assert.match(html, /id="structured"/);
assert.match(html, /function render\(text\)/);
assert.match(html, /render\(text\);/);
assert.match(html, /window\.PaymentLensReport\.parse\(text\)/);
assert.doesNotMatch(html, /innerHTML\s*=/);

const inline = html.match(/<script>\s*([\s\S]+?)\s*<\/script>/);
assert.ok(inline, 'missing inline UI script');
new Function(inline[1]); // compile only; no DOM required
// BA-facing copy is intentionally separate from developer/evidence terminology.
for (const label of [
  'Downstream code path', 'Original request field', 'Not verified',
  'Where the value flows', 'Potential issue · needs validation',
  'What to confirm next', 'See supporting code evidence',
  'Review upstream source evidence'
]) {
  assert.ok(html.includes(label), 'Missing BA label: ' + label);
}
assert.doesNotMatch(html, /named local start|Original API field provenance|Stages are grouped by source file location/);
assert.match(html, /data\.risk\.replace\(\/\^Analyst hypothesis:/);
console.log('PASS BA copy: readable summary and original technical evidence retained');
console.log('PASS UI wiring: formatter loaded, structured rendering invoked, script compiles');
