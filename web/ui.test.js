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
console.log('PASS UI wiring: formatter loaded, structured rendering invoked, script compiles');
