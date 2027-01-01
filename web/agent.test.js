'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

/**
 * Lightweight DOM simulation to test the actual Agent UI wiring and priority
 * hierarchy without running a browser, fetching an API, or exposing a key.
 */
class Node {
  constructor(tag = 'div') {
    this.tag = tag;
    this.children = [];
    this.textContent = '';
    this.className = '';
    this.hidden = false;
    this.disabled = false;
    this.checked = false;
    this.value = '';
    this.listeners = {};
  }
  append(...children) { this.children.push(...children); }
  replaceChildren(...children) { this.children = [...children]; }
  get childNodes() { return this.children; }
  addEventListener(event, callback) { this.listeners[event] = callback; }
}

const ids = {};
for (const id of [
  'agentRequirement', 'agentSourceSet', 'agentMarket', 'agentPaymentType',
  'agentUseAi', 'agentRun', 'agentExport', 'agentStatus', 'agentResult',
  'agentView', 'agentPaymentExample', 'agentRefundExample'
]) ids[id] = new Node('input');
ids.agentRequirement.value = 'Introduce beneficiary name validation for VN IBFT payments';
ids.agentSourceSet.value = 'payments';
ids.agentMarket.value = 'VN';
ids.agentPaymentType.value = 'IBFT';

let response;
const document = {
  getElementById: id => ids[id],
  createElement: tag => new Node(tag),
  body: new Node('body')
};
const sandbox = {
  document, window: { confirm: () => true },
  console,
  fetch: async (url, args) => {
    assert.equal(url, '/api/investigate');
    assert.equal(JSON.parse(args.body).useAi, ids.agentUseAi.checked);
    return {ok: true, json: async () => response};
  }
};
const source = fs.readFileSync('web/agent.js', 'utf8');
vm.runInNewContext(source, sandbox);

function walk(root) {
  return [root, ...root.children.flatMap(walk)];
}
function allText(root) {
  return walk(root).map(n => n.textContent).join(' ');
}
function classes(root, label) {
  return walk(root).filter(n => n.className.split(' ').includes(label));
}
function baseReport() {
  return {
    schema: 'paymentlens.investigation.v2',
    mode: 'LLM planner [gemini]',
    stop: 'FINISHED', readiness: 'NOT_DETERMINED',
    sourceRevision: 'unit-test', summary: {},
    findings: [
      {id:'E1', inputName:'cityCode', reviewTier:'FIRST_VERIFY',
        priorityReason:'A source-backed upstream branch may supply null.',
        nextChecks:['Confirm optional cityCode contract.', 'Check deployment flags.', 'Test missing inputs.'],
        counterevidence:'INCONCLUSIVE',
        evidence:[{id:'E4',level:'CONDITIONAL',file:'orchestrator/PaymentOrchestrator.java',
          line:20, statement:'Possible upstream branch: POSSIBLE_NULL_ALTERNATIVE'}]},
      {id:'E2', inputName:'countryCode', reviewTier:'WATCH',
        priorityReason:'Source dependency context, not a separate defect.',
        sourceAnchor:{file:'src/Demo.java',line:9},evidence:[]},
      {id:'E3', inputName:'currencyCode', reviewTier:'WATCH',
        priorityReason:'Source dependency context, not a separate defect.',
        sourceAnchor:{file:'src/Demo.java',line:11},evidence:[]}
    ],
    unknowns:['Deployment dispatch unknown'], audit:{history:[]}
  };
}

(async () => {
  response = baseReport();
  await ids.agentRun.listeners.click();
  assert.equal(ids.agentResult.hidden, false);
  assert.equal(classes(ids.agentView, 'agent-first-review').length, 1,
    'One primary review card should be visible');
  assert.equal(classes(ids.agentView, 'agent-watch-disclosure').length, 1,
    'Ordinary dependencies should be a single collapsible group');
  assert.equal(classes(ids.agentView, 'agent-watch-item').length, 2,
    'All contextual dependencies remain accessible without front-page clutter');
  const watch = classes(ids.agentView, 'agent-watch-disclosure')[0];
  assert.equal(watch.tag, 'details', 'watch list must be collapsed by default');
  assert.match(allText(ids.agentView), /Confirm optional cityCode contract/);
  assert.match(allText(ids.agentView), /not a confirmed bug/i);
  assert.match(allText(watch), /countryCode/);
  assert.match(allText(watch), /currencyCode/);
  assert.equal(classes(ids.agentView, 'agent-metric').length, 0,
    'Raw engineering counts should not occupy first reading of the report');

  response = {...baseReport(), findings:[], unknowns:[]};
  await ids.agentRun.listeners.click();
  assert.equal(classes(ids.agentView, 'agent-first-review').length, 0,
    'Negative route must not invent a priority finding');
  assert.match(allText(ids.agentView), /not evidence of a safe or complete feature/i);

  response = {...baseReport(), stop:'PLANNER_ERROR', unknowns:['Model provider unavailable']};
  await ids.agentRun.listeners.click();
  assert.equal(classes(ids.agentView, 'agent-incomplete-notice').length, 1,
    'Incomplete investigations need a prominent warning');
  assert.match(allText(ids.agentView), /priorities may be incomplete/i);

  console.log('PASS triage-first Agent UI: primary finding, collapsed watch list, negatives and incomplete runs');
})().catch(error => { console.error(error); process.exitCode = 1; });
