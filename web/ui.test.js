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
assert.match(html, /<script src="\/agent\.js"><\/script>/);
assert.match(html, /id="agentRun"/);
assert.match(html, /id="agentRefundExample"/);
assert.match(html, /id="agentExport"/);
const agent = fs.readFileSync('web/agent.js', 'utf8');
assert.match(agent, /\/api\/investigate/);
assert.match(agent, /JSON\.stringify\(lastReport, null, 2\)/);
assert.match(agent, /findings/);
assert.match(agent, /\.textContent\s*=/);
assert.doesNotMatch(agent, /innerHTML\s*=/);
assert.doesNotMatch(agent, /GEMINI_API_KEY|OPENAI_API_KEY|sk-[a-zA-Z0-9]/);
new Function(agent); // syntax check without browser or remote API

const inline = html.match(/<script>\s*([\s\S]+?)\s*<\/script>/);
assert.ok(inline, 'missing inline UI script');
new Function(inline[1]); // compile only; no DOM required
console.log('PASS UI wiring: formatter loaded, structured rendering invoked, script compiles');
