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

  function evidenceDisclosure(finding) {
    const details = el('details', 'agent-details');
    const evidence = Array.isArray(finding.evidence) ? finding.evidence : [];
    details.append(el('summary', '', 'Source evidence (' + evidence.length + ' records)'));
    for (const item of evidence) {
      const row = el('div', 'agent-evidence');
      row.append(el('div', 'agent-source',
        (item.id || '') + ' · ' + (item.level || 'UNKNOWN') + ' · '
        + (item.file || 'unaddressable') + ':' + (item.line || '?')));
      row.append(el('p', '', item.statement || ''));
      if (item.exactSymbol) row.append(el('code', '', item.exactSymbol));
      details.append(row);
    }
    return details;
  }

  function appendChecks(parent, checks, limit) {
    const list = el('ol', 'agent-checks');
    for (const check of (Array.isArray(checks) ? checks : []).slice(0, limit)) {
      list.append(el('li', '', check));
    }
    if (list.childNodes.length) parent.append(list);
  }

  function render(data) {
    view.replaceChildren();
    result.hidden = false;
    exportButton.disabled = false;
    const complete = data.stop === 'FINISHED';
    const findings = Array.isArray(data.findings) ? data.findings : [];
    // Tiers are assigned server-side from source evidence. The browser MUST
    // NOT invent urgency from field names, LLM explanations or candidate count.
    const priority = findings.filter(f => f.reviewTier === 'FIRST_VERIFY');
    const watch = findings.filter(f => f.reviewTier !== 'FIRST_VERIFY');

    const heading = el('div', 'agent-result-head');
    const intro = el('div');
    intro.append(
      el('div', 'eyebrow', 'SOURCE-ONLY REVIEW · ' + (data.mode || '')),
      el('h3', 'agent-result-title', 'Where to focus first')
    );
    heading.append(intro, el('span', 'agent-status-chip ' +
      (complete ? 'finished' : 'incomplete'),
      complete ? 'Investigation completed' : 'Investigation incomplete'));
    view.append(heading);

    // The stop state is a tool-workflow status, never a feature readiness verdict.
    if (!complete) {
      view.append(el('p', 'agent-incomplete-notice',
        'The investigation stopped (' + String(data.stop || 'UNKNOWN') +
        '). Findings and priorities may be incomplete. Review the limits before deciding next steps.'));
    }
    view.append(el('p', 'agent-caution',
      'Priority means "verify this first", not a confirmed bug or business severity. ' +
      'Source evidence cannot determine runtime values or deployment readiness.'));

    const overview = el('div', 'agent-attention-overview');
    const primaryStat = el('div', 'agent-attention-number');
    primaryStat.append(el('strong', '', priority.length), el('span', '',
      'First to verify'));
    const secondaryStat = el('div', 'agent-attention-number subdued');
    secondaryStat.append(el('strong', '', watch.length), el('span', '',
      'Dependencies to keep in view'));
    overview.append(primaryStat, secondaryStat);
    view.append(overview);

    view.append(el('h4', 'agent-section-title', '1 · Verify first'));
    if (!priority.length) {
      view.append(el('p', 'agent-empty',
        'No source-backed possible-null branch was elevated by these bounded checks. ' +
        'This is not evidence of a safe or complete feature.'));
    } else {
      for (const finding of priority) {
        const card = el('article', 'agent-finding agent-first-review');
        const top = el('div', 'agent-finding-top');
        top.append(el('h5', '', finding.inputName || 'Unnamed source input'),
          el('span', 'agent-priority input-review', 'Verify input contract'));
        card.append(top);
        card.append(el('p', 'agent-explanation',
          finding.priorityReason || 'A source-backed upstream branch may supply a missing input.'));
        card.append(el('h6', '', 'Recommended next checks'));
        appendChecks(card, finding.nextChecks, 3);
        const nullEvidence = (finding.evidence || []).find(item =>
          String(item.statement || '').startsWith('Possible upstream branch: POSSIBLE_NULL_ALTERNATIVE'));
        if (nullEvidence) {
          card.append(el('p', 'agent-source',
            'Why it is first: potential null branch · ' +
            (nullEvidence.file || 'unaddressable') + ':' + (nullEvidence.line || '?')));
        }
        card.append(el('p', 'agent-source',
          'Counterevidence: ' + (finding.counterevidence || 'NOT_RUN') +
          ' · No runtime failure verified'));
        card.append(evidenceDisclosure(finding));
        view.append(card);
      }
    }

    view.append(el('h4', 'agent-section-title', '2 · Keep in view'));
    if (watch.length) {
      const disclosure = el('details', 'agent-watch-disclosure');
      disclosure.append(el('summary', '', watch.length +
        ' additional source dependencies · expand when reviewing the implementation'));
      disclosure.append(el('p', 'agent-explanation',
        'These inputs are connected to the selected source path but have no comparable ' +
        'possible-null signal in this bounded investigation. They are not separate proven defects.'));
      for (const finding of watch) {
        const item = el('div', 'agent-watch-item');
        item.append(el('strong', '', finding.inputName || 'Unparsed source candidate'),
          el('p', 'agent-explanation', finding.priorityReason || 'Source dependency context.'));
        const anchor = finding.sourceAnchor || {};
        item.append(el('p', 'agent-source',
          (anchor.file || 'unaddressable') + ':' + (anchor.line || '?')));
        item.append(evidenceDisclosure(finding));
        disclosure.append(item);
      }
      view.append(disclosure);
    } else {
      view.append(el('p', 'agent-empty',
        'No additional candidate dependencies were recorded in this bounded investigation.'));
    }

    const limitations = el('details', 'agent-details');
    const unknowns = Array.isArray(data.unknowns) ? data.unknowns : [];
    limitations.append(el('summary', '', 'Open questions and investigation limits (' +
      unknowns.length + ')'));
    const unknownList = el('ul', 'agent-checks');
    for (const item of unknowns) unknownList.append(el('li', '', item));
    if (!unknowns.length) unknownList.append(el('li', '',
      'Production input values and deployed configuration are not verified by source analysis.'));
    limitations.append(unknownList);
    view.append(limitations);

    const history = el('details', 'agent-details');
    const steps = data.audit && Array.isArray(data.audit.history) ? data.audit.history : [];
    history.append(el('summary', '', 'Technical audit: ' + steps.length + ' investigation actions'));
    const log = el('ol', 'agent-audit');
    for (const step of steps) log.append(el('li', '',
      step.action + (step.evidenceId ? ' ' + step.evidenceId : '') +
      ' → ' + step.outcome + ' (+' + step.addedEvidence + ' source records)' +
      (step.reason ? ' · ' + step.reason : '')));
    history.append(log);
    view.append(history);

    view.append(el('p', 'agent-footnote',
      'Source revision: ' + (data.sourceRevision || 'UNVERIFIED') +
      ' · Readiness: ' + (data.readiness || 'NOT_DETERMINED') +
      ' · Findings: ' + findings.length));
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
