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

### Priority quality vs. candidate discovery

The benchmark now scores **two different outputs** against the *same frozen*
priority-hidden-input labels:

- **All candidates:** every source-backed prerequisite anchor that the Agent
  records. Normal parameters still count in this denominator, even when the
  UI collapses them under "Keep in view".
- **First verify:** only findings marked `FIRST_VERIFY` by the exact
  `InvestigationReportV2` JSON contract used in the browser. An observed
  possible-null upstream alternative is necessary but **not sufficient**:
  a selected source-flow investigation and counterevidence check must have
  completed, and the Agent must have stopped as `FINISHED`. Incomplete runs
  cannot manufacture a high-priority assessment.

These metrics describe **review order under these frozen synthetic labels**,
not real defect severity, business risk, or independently measured end-user
accuracy. A precision gain from separating ordinary parameters does not
mean that the underlying candidate detector produced fewer false positives.

The benchmark also records a **source anchor location audit** with three
mutually exclusive statuses: a valid Java file and line within the analyzed
source root, an explicitly unanchored fact, or an invalid/out-of-range
location. This is strictly a **file/line addressability** check and must
never be called semantic citation verification: whether a statement is
logically supported by its cited code remains unevaluated.

## Product demo readiness: implemented foundation and remaining gates

1. **Evaluation — initial fixture done, broader quality gate open.**
   A frozen six-case baseline and a transparent comparison after explicit
   refund route-selector mappings are in CI. The observed deterministic
   priority-hidden-input recall improved from 0.50 to 1.00 on the same tiny
   sample; micro precision remained 0.33. This is not a representative
   multi-domain or real Gemini reliability estimate. Independent cases,
   path-citation correctness and actual billing remain unmeasured.
2. **Structured report — initial V2 done.** `InvestigationReportV2` now
   groups factual source anchors with the actions that actually produced
   evidence, surfaces nullable upstream branches for earlier input-contract
   review, and keeps other candidates in context review. JSON contains
   review steps, incomplete/unknown outcomes and a complete audit history.
   No source-only output claims a defect or deployment readiness.
3. **Agent UI — first integrated version done.** The local-only
   `/api/investigate` endpoint runs the full bounded Agent, optionally with
   a server-configured Gemini planner. The browser uses safe DOM text nodes,
   shows findings before technical audit, and exports JSON. It supports two
   allowlisted fictional source sets, with role mapping controlled by a
   scoped explicit TSV rather than invented business semantics. There is
   a loading state but **not** streamed per-action progress or server-side
   cancel/pause yet.
4. **Demo QA — open.** CI checks Java contract, two fixture investigations,
   opt-in and origin/input boundaries, and JavaScript wiring. Manual
   visual/responsive browser QA, additional held-out domains, robust failure
   flows, citation navigation, cost monitoring and comparison with a
   general coding agent still need validation.

The initial benchmark is now in CI. `DependencyGraphBuilder.analyze(root)`
has also been made **quiet by default** for Agent, Web and evaluation library
callers; the standalone `DependencyGraphBuilder` CLI keeps its explicit,
verbose graph diagnostics. This preserves evidence and prevents the large raw
call graph from masking the actual investigation output.

**Next engineering goal:** improve priority precision, verify source references
and complete visual browser QA. Keep benchmark labels isolated; do not weaken
the conservative source-only/unknown boundary to make the UI look convincing.
