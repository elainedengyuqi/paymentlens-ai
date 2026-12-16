'use strict';
const assert = require('node:assert/strict');
const { parse } = require('./report.js');

const report = [
  '# PaymentLens requirement impact analysis',
  '**Input requirement:** We are introducing VN IBFT Name Validation.',
  '**Outcome:** SUPPORTED',
  '## Vietnam IBFT — Name Validation lookup depends on CityCode',
  '**Affected component (analyst context):** SCPAY Core preprocessor / Client Management configuration lookup',
  '**Evidence scope:** Downstream path from the named start to the named target only.',
  '**Downstream path status:** CONFIRMED',
  '**Original source provenance:** NOT ESTABLISHED (incoming evidence: PARTIAL_UPSTREAM)',
  '### Code evidence (downstream path)',
  '1. CONFIRMED ARGUMENT_BINDING at `payment-orchestrator/PaymentOrchestrator.java:26`',
  '   - `local Example#cityCode` → `parameter Core#cityCode`',
  '2. PARTIAL ARGUMENT_BINDING at `scpay-core/VietnamIbftPreprocessor.java:24`',
  '   - `parameter Core#cityCode` → `parameter Config#city`',
  '### Incoming evidence at the start boundary',
  '- PARTIAL LOCAL_ORIGIN at `payment-orchestrator/PaymentOrchestrator.java:20`: `null` → `local Example#cityCode`',
  '### Potential impact — analyst hypothesis (not code-confirmed)',
  'CityCode may be missing in the fictional workflow.',
  '### Open questions — human confirmation required',
  '- Where does cityCode come from?',
  '- Is the config enabled?'
].join('\n');

const parsed = parse(report);
assert.equal(parsed.mode, 'supported');
assert.equal(parsed.hops.length, 2);
assert.equal(parsed.hops[0].status, 'CONFIRMED');
assert.equal(parsed.hops[1].status, 'PARTIAL');
assert.equal(parsed.status, 'CONFIRMED'); // copied verbatim; never recomputed/promoted
assert.match(parsed.provenance, /NOT ESTABLISHED/);
assert.deepEqual(parsed.stages, ['payment-orchestrator', 'scpay-core']);
assert.equal(parsed.questions.length, 2);
assert.match(parsed.incoming, /PARTIAL/);
assert.match(parsed.risk, /may be missing/);

assert.equal(parse('# Exploratory analysis — no validated business impact finding').mode, 'exploratory');
assert.equal(parse(report.replace('**Outcome:** SUPPORTED', '**Outcome:** UNSUPPORTED_REQUIREMENT')).mode, 'exploratory');
assert.equal(parse(report.replace('2. PARTIAL ARGUMENT_BINDING', '2. MALFORMED ARGUMENT_BINDING')).mode, 'raw');
assert.equal(parse(report.replace('**Original source provenance:** NOT ESTABLISHED', '**Original source provenance:** CONFIRMED')).provenance.startsWith('CONFIRMED'), true);
// The formatter must be presentation-only. It preserves even unexpected statuses,
// and does not declare them accurate. A changed underlying report remains inspectable.
assert.equal(parse(report.replace('### Code evidence (downstream path)', '### Unknown evidence')).mode, 'raw');
console.log('PASS report parser: verified structure, partial evidence, exploratory and fallback cases');
