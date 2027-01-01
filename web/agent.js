/*
 * Full Agent Investigation UI. Presentation only: never derives new source
 * facts or upgrades conditional evidence. No API keys in browser code.
 */
(() => {
  'use strict';

  const byId = (id) => document.getElementById(id);
  const requirement = byId('agentRequirement');
  const sourceSet = byId('agentSourceSet');
  const market = byId('agentMarket');
  const paymentType = byId('agentPaymentType');
  const useAi = byId('agentUseAi');
  const runButton = byId('agentRun');
  const exportButton = byId('agentExport');
  const status = byId('agentStatus');
  const result = byId('agentResult');
  const view = byId('agentView');
  let lastReport = null;

  function el(tag, cls, text) {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text !== undefined) node.textContent = String(text);
    return node;
  }

  function selectedExample(name) {
    sourceSet.value = name;
    if (name === 'refunds') {
      requirement.value = 'Introduce manual review for US REFUND submissions';
      market.value = 'US'; paymentType.value = 'REFUND';
    } else {
      requirement.value = 'Introduce beneficiary name validation for VN IBFT payments';
      market.value = 'VN'; paymentType.value = 'IBFT';
    }
    requirement.focus();
  }

  byId('agentPaymentExample').addEventListener('click', () => selectedExample('payments'));
  byId('agentRefundExample').addEventListener('click', () => selectedExample('refunds'));
  sourceSet.addEventListener('change', () => selectedExample(sourceSet.value));

  function render(data) {
    view.replaceChildren();
    result.hidden = false;
    exportButton.disabled = false;
    const summary = data.summary || {};
    const complete = data.stop === 'FINISHED';
    const heading = el('div', 'agent-result-head');
    const intro = el('div');
    intro.append(
      el('div', 'eyebrow', 'SOURCE-EVIDENCED INVESTIGATION · ' + (data.mode || '')),
      el('h3', 'agent-result-title', complete ? 'Investigation completed' : 'Investigation interrupted')
    );
    const stop = el('span', 'agent-status-chip ' + (complete ? 'finished' : 'incomplete'), data.stop || 'UNKNOWN');
    heading.append(intro, stop);
    view.append(heading, el('p', 'agent-caution', data.scopeNotice ||
      'Source-only review: results are not proof of deployment readiness.'));

    const metrics = el('div', 'agent-metrics');
    const counts = [
      ['Potential inputs', summary.candidateCount ?? 0],
      ['Input-contract checks', summary.inputContractReviewCount ?? 0],
      ['Evidence records', summary.evidenceCount ?? 0],
      ['Agent actions', summary.actionCount ?? 0]
    ];
    for (const [label, value] of counts) {
      const card = el('div', 'agent-metric');
      card.append(el('span', '', label), el('strong', '', value));
      metrics.append(card);
    }
    view.append(metrics);

    const findings = Array.isArray(data.findings) ? data.findings : [];
    view.append(el('h4', 'agent-section-title', 'Potential prerequisites (' + findings.length + ')'));
    if (!findings.length) {
      view.append(el('p', 'agent-empty',
        'No source-backed prerequisite was promoted for this declared route. This is not proof that the feature is ready.'));
    }
    for (const finding of findings) {
      const card = el('article', 'agent-finding');
      const top = el('div', 'agent-finding-top');
      top.append(el('h5', '', finding.title || finding.inputName || 'Unparsed source candidate'),
        el('span', 'agent-priority ' + (
          finding.priority === 'REVIEW_INPUT_CONTRACT' ? 'input-review' : 'context-review'),
          finding.priority === 'REVIEW_INPUT_CONTRACT' ? 'Input contract review' : 'Context review'));
      card.append(top, el('p', 'agent-explanation', finding.explanation || ''));
      const anchor = finding.sourceAnchor || {};
      card.append(el('p', 'agent-source',
        'Source anchor: ' + (anchor.file || 'unaddressable') + ':' + (anchor.line || '?')
        + ' · ' + (anchor.level || 'CONDITIONAL')));
      const signal = el('div', 'agent-signal-row');
      signal.append(el('span', 'agent-signal', finding.flowEvidenceObserved ? 'Exact-symbol flow seen' : 'Flow not established'));
      signal.append(el('span', 'agent-signal', finding.sourceConfigObserved ? 'Source config seen' : 'No source config evidence'));
      signal.append(el('span', 'agent-signal', finding.hasPossibleNullBranch ? 'Possible null branch' : 'Null branch not observed'));
      signal.append(el('span', 'agent-signal', 'Countercheck: ' + (finding.counterevidence || 'NOT_RUN')));
      card.append(signal);

      card.append(el('h6', '', 'Suggested validation'));
      const nextChecks = el('ul', 'agent-checks');
      for (const check of (finding.nextChecks || [])) nextChecks.append(el('li', '', check));
      card.append(nextChecks);

      const evidence = el('details', 'agent-details');
      const facts = Array.isArray(finding.evidence) ? finding.evidence : [];
      evidence.append(el('summary', '', 'View source evidence (' + facts.length + ')'));
      for (const item of facts) {
        const row = el('div', 'agent-evidence');
        row.append(el('div', 'agent-source',
          (item.id || '') + ' · ' + (item.level || 'UNKNOWN') + ' · '
          + (item.file || 'unaddressable') + ':' + (item.line || '?')));
        row.append(el('p', '', item.statement || ''));
        if (item.exactSymbol) row.append(el('code', '', item.exactSymbol));
        evidence.append(row);
      }
      card.append(evidence);
      view.append(card);
    }

    const unresolved = el('details', 'agent-details');
    const unknowns = Array.isArray(data.unknowns) ? data.unknowns : [];
    unresolved.append(el('summary', '',
      'Unverified context and limits (' + unknowns.length + ')'));
    const list = el('ul', 'agent-checks');
    for (const entry of unknowns) list.append(el('li', '', entry));
    if (!unknowns.length) list.append(el('li', '',
      'Runtime input values and deployment configuration are not verified by source analysis.'));
    unresolved.append(list); view.append(unresolved);

    const history = el('details', 'agent-details');
    const steps = data.audit && Array.isArray(data.audit.history) ? data.audit.history : [];
    history.append(el('summary', '', 'Technical audit trail (' + steps.length + ' tool actions)'));
    const log = el('ol', 'agent-audit');
    for (const step of steps) log.append(el('li', '',
      step.action + (step.evidenceId ? ' ' + step.evidenceId : '')
      + ' → ' + step.outcome + ' (+' + step.addedEvidence + ' evidence)'
      + (step.reason ? ' · ' + step.reason : '')));
    history.append(log); view.append(history);
    view.append(el('p', 'agent-footnote',
      'Source revision: ' + (data.sourceRevision || 'UNVERIFIED')
      + ' · Readiness: ' + (data.readiness || 'NOT_DETERMINED')
      + ' · Counterchecks remaining: ' + (summary.counterchecksOutstanding ?? '?')
    ));
  }

  runButton.addEventListener('click', async () => {
    const story = requirement.value.trim();
    const m = market.value.trim(), p = paymentType.value.trim();
    if (!story || story.length > 4000) {
      status.textContent = 'Enter a requirement of at most 4,000 characters.'; return;
    }
    if (!/^[A-Za-z0-9_-]{1,32}$/.test(m) || !/^[A-Za-z0-9_-]{1,32}$/.test(p)) {
      status.textContent = 'Market and type need 1–32 letters, digits, underscores or dashes.'; return;
    }
    if (useAi.checked && !window.confirm(
      'Run the full investigation with an external LLM? The server may send selected '
      + 'fictional source evidence and your requirement to its configured provider. '
      + 'The bounded run can make many API calls and incur quota/cost. Continue?')) return;

    lastReport = null;
    exportButton.disabled = true;
    runButton.disabled = true;
    result.hidden = false;
    view.replaceChildren();
    view.append(el('div', 'agent-loading', 'Investigating source paths and prerequisites…'));
    status.textContent = useAi.checked
      ? 'Agent running · External LLM planner enabled'
      : 'Agent running · Deterministic source-only planner';
    try {
      const response = await fetch('/api/investigate', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          requirement: story, sourceSet: sourceSet.value,
          market: m, paymentType: p, useAi: useAi.checked
        })
      });
      if (!response.ok) {
        const error = await response.text();
        throw new Error(error || 'Investigation request failed');
      }
      const doc = await response.json();
      if (doc.schema !== 'paymentlens.investigation.v2'
          || !Array.isArray(doc.findings) || !doc.audit) {
        throw new Error('Unrecognized report format: cannot safely render findings');
      }
      lastReport = doc;
      render(doc);
      status.textContent = doc.stop === 'FINISHED'
        ? 'Investigation complete · Review findings and unknowns'
        : 'Investigation stopped: ' + doc.stop + ' · Findings may be incomplete';
    } catch (error) {
      view.replaceChildren();
      view.append(el('p', 'agent-empty',
        'Unable to finish: ' + String(error && error.message ? error.message : 'local endpoint unavailable')));
      status.textContent = 'Agent investigation unavailable';
    } finally {
      runButton.disabled = false;
    }
  });

  exportButton.addEventListener('click', () => {
    if (!lastReport) return;
    const json = JSON.stringify(lastReport, null, 2);
    const url = URL.createObjectURL(new Blob([json], {type:'application/json'}));
    const link = document.createElement('a');
    link.href = url;
    link.download = 'paymentlens-investigation-report.json';
    document.body.append(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
  });
})();
