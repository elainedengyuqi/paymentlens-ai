# MVP 2.2 — Blind candidate evaluation (v0.1)

This is a **reproducible evaluation harness**, not an assertion that the Agent has
already generalized or that source-only prerequisite candidates are defects.

## What is actually blinded

- The task requirement and selected feature route go to the Agent.
- The Java sources under each case's `source_root` are analyzed.
- Ground-truth hidden-input labels and case classification live only in
  `evaluation/benchmark.tsv`. They are **never included in model prompts,
  the Agent snapshot or the Java analyzer's input directory**.
- The source fixtures themselves contain no benchmark labels.
- Source facts remain distinct from runtime behavior and deployed configuration.

The current positive set includes a familiar VN IBFT case and a separate US
refund manual-review fixture. Negative controls use nonmatching declared
routes, missing route selectors and unrelated requirements. This small
benchmark is **not** a statistically meaningful or genuinely unseen sample.
Before claiming generalization, freeze this suite, ask independent reviewers to
author more cases in multiple business domains and keep their labels inaccessible
to the development process.

## How to run

From the repository root, on JDK 21:

```bash
mkdir -p out
find repositories -name '*.java' -type f -print0 | xargs -0 javac -d out

# Offline, zero model calls (deterministic baseline)
java --add-modules jdk.compiler -cp out com.paymentlens.demo.BlindEvaluationCli

# Offline harness integrity + isolated fixture smoke test
java --add-modules jdk.compiler -cp out com.paymentlens.demo.BlindEvaluationCliTest

# Real LLM: run ONE case first; provider credentials stay in local environment.
export PAYMENTLENS_LLM_PROVIDER=gemini
export GEMINI_MODEL=gemini-3.5-flash-lite
# Load GEMINI_API_KEY securely in the terminal. Never share or commit it.
java --add-modules jdk.compiler -cp out   com.paymentlens.demo.BlindEvaluationCli --ai --case refund-positive
```

Running `--ai` without `--case` may issue many API requests and hit free-tier
rate limits. Each logical model decision may also incur a single HTTP 503 retry.
The harness reports *logical* LLM calls, not exact billable provider requests
or tokens. CI runs the deterministic baseline only; it never calls paid models.

## How to read the results

- Predicted candidates are **source-backed Agent evidence entries**, not freeform
  LLM assertions. The evaluator extracts `input=...` from current structured-
  origin evidence statements. Unknown formats are explicitly counted as
  `unparsed` rather than assumed absent. Replace this legacy extraction with
  typed candidate fields before extending to other languages.
- TP, FP, FN compare predictions with **pre-labelled priority hidden inputs**.
  Ordinary contextual inputs that appear in source may be counted as FPs by
  this particular target. These are not proof of defective static analysis.
- Precision/recall are micro-averages over the chosen cases only. Empty
  negatives support evidence for abstention; they are not proof of readiness.
- An interrupted, non-FINISHED, or partially checked run is marked incomplete.
  `FINISHED` means only that the bounded procedure completed.
- Actions, logical model calls and elapsed time are reported to allow cost
  comparisons, but duration includes source analysis and is not a provider
  billing measurement.
- Ground truth currently captures candidate names, **not** complete path-
  citation correctness, severity, actionable validity or runtime defects.

## Product demo readiness: planned gates (not yet implemented)

1. **Evaluation:** Frozen, independently authored multi-domain cases with
   explicit positive and negative labels; report recall, priority precision,
   source citation correctness, unsupported/unknown outcomes and LLM cost.
2. **Human-readable report:** Executive question, candidate-priority reasoning,
   evidence chain and explicit unknowns/validation plan. Keep the raw action log
   in a collapsed audit tab. Avoid claiming an input is absent or a defect
   where only a possible source branch is known.
3. **Agent UI:** Integrate the **full investigation workflow** into the existing
   local Web demo (which currently has only a separate AI interpretation step).
   Display loading/progress, cancellation if supported, findings grouped by
   priority, source references, verified/conditional status and a portable
   report. Keep Gemini keys server-side, never in JavaScript or the browser.
4. **Demo QA:** Test no-findings and failure states, invalid inputs, no API
   credits, quota, model overload, browser rendering and evidence links;
   compare with a coding-agent baseline before making efficacy claims.

The initial benchmark is now in CI. `DependencyGraphBuilder.analyze(root)`
has also been made **quiet by default** for Agent, Web and evaluation library
callers; the standalone `DependencyGraphBuilder` CLI keeps its explicit,
verbose graph diagnostics. This preserves evidence and prevents the large raw
call graph from masking the actual investigation output.

The immediate next engineering goal after evaluating the first frozen suite is
**a clear, evidence-grounded report schema and report renderer**, not a visual
skin over the existing 47,000-line scanner trace.
