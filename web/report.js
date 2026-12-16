/*
 * Presentation-only parser for the current Java Markdown output.
 * It never creates or upgrades evidence. Unknown/malformed reports fall back
 * to the original source text. Node exports support deterministic tests.
 */
(function (root) {
  'use strict';

  function parse(text) {
    if (typeof text !== 'string') return { mode: 'raw', raw: '' };
    if (!text.includes('**Outcome:** SUPPORTED')) {
      return { mode: 'exploratory', raw: text };
    }
    const title = (text.match(/^## (.+)$/m) || [])[1];
    const status = (text.match(/^\*\*Downstream path status:\*\* (CONFIRMED|PARTIAL|UNRESOLVED)$/m) || [])[1];
    const provenance = (text.match(/^\*\*Original source provenance:\*\* (.+)$/m) || [])[1];
    const affected = (text.match(/^\*\*Affected component \(analyst context\):\*\* (.+)$/m) || [])[1];
    const extract = (start, end) => {
      const i = text.indexOf(start);
      if (i < 0) return '';
      const tail = text.slice(i + start.length);
      const stop = end ? tail.indexOf(end) : -1;
      return (stop >= 0 ? tail.slice(0, stop) : tail).trim();
    };
    const evidence = extract('### Code evidence (downstream path)', '### Incoming evidence at the start boundary');
    const incoming = extract('### Incoming evidence at the start boundary', '### Potential impact');
    const risk = extract('### Potential impact — analyst hypothesis (not code-confirmed)', '### Open questions');
    const questions = extract('### Open questions — human confirmation required', null)
      .split('\n').filter(line => /^- /.test(line)).map(line => line.slice(2).trim());
    const lines = evidence.split('\n');
    const hops = [];
    for (let i = 0; i < lines.length; i++) {
      const match = lines[i].match(/^(\d+)\. (CONFIRMED|PARTIAL|UNRESOLVED) ([A-Z_]+) at `([^\n`]+):(\d+)`$/);
      if (!match) continue;
      const symbols = (lines[i + 1] || '').match(/^\s+- `(.+)` → `(.+)`$/);
      if (!symbols) return { mode: 'raw', raw: text };
      hops.push({
        index: Number(match[1]), status: match[2], kind: match[3],
        file: match[4], line: Number(match[5]),
        origin: symbols[1], destination: symbols[2]
      });
    }
    // Fail closed if the known format changes; never derive a confirmed
    // hop count or component flow from incomplete parsing.
    if (!title || !status || !provenance || !affected || !risk ||
        hops.length === 0 || !questions.length || hops.some((hop,i) => hop.index !== i+1)) {
      return { mode: 'raw', raw: text };
    }
    const weakest = hops.some(h => h.status === 'UNRESOLVED') ? 'UNRESOLVED'\n      : hops.some(h => h.status === 'PARTIAL') ? 'PARTIAL' : 'CONFIRMED';\n    if (weakest !== status || !provenance.startsWith('NOT ESTABLISHED')) {\n      return { mode: 'raw', raw: text };\n    }\n    // The displayed component stages are ONLY the evidence files seen in
    // sequence. Never append an unobserved business component.
    const stages = [];
    for (const hop of hops) {
      const label = hop.file.split('/')[0];
      if (stages[stages.length - 1] !== label) stages.push(label);
    }
    return { mode: 'supported', raw: text, title, status, provenance,
      affected, risk, questions, hops, incoming, stages };
  }
  const api = { parse };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.PaymentLensReport = api;
})(typeof window !== 'undefined' ? window : this);
