# MVP 2.2 — priority triage quality snapshot (offline, v0.1)

**Reference run:** [GitHub Actions #53078584905](https://github.com/elainedengyuqi/paymentlens-ai/actions/runs/53078584905)
**Provider calls:** none (deterministic baseline, not Gemini).
**Scope:** six small **developer-authored** synthetic source scenarios; frozen labels in
`evaluation/benchmark.tsv`. Labels never entered the model, analyzer or report renderer.

| Measure | Source-backed candidates | UI "First verify" |
|---|---:|---:|
| Positive hidden-input labels found (TP) | 2 | 2 |
| Other inputs incorrectly promoted under the priority-label rubric (FP) | 4 | 0 |
| Priority hidden inputs missed (FN) | 0 | 0 |
| Micro precision against the priority labels | **33%** | **100%** |
| Micro recall against the priority labels | **100%** | **100%** |

Case detail:
- VN IBFT: candidate set `cityCode, countryCode, currencyCode`;
  **first verify = `cityCode`**.
- US refund review: candidate set `currencyCode, regionCode, sellerSegment`;
  **first verify = `sellerSegment`**.
- All four negative/off-route/unrelated controls abstained from producing source
  prerequisite candidates.

**What this means:** keeping ordinary inputs as a collapsed context group, while
giving potential-null-input-contract paths the top review slot, accurately
matches the two *developer-authored* top-priority labels in this tiny suite.
This improves the **review interface**, not the candidate detector's actual
false-positive rate. Do not describe these 100% values as generic agent
precision, business impact correctness, runtime defect detection, or Gemini
reliability.

**Citation addressability audit:** 42 existing Java source file/line anchors,
0 unanchored and 0 invalid references within these source runs. This is
only a syntactic **file/line location check**. It does not prove that a source
line supports its corresponding technical conclusion or verifies production
settings.

The report renderer now also applies a conservative gate: it does not elevate
an apparent possible-null source branch unless a source-flow investigation,
a completed counterevidence check and a `FINISHED` investigation are present.
This gate is separately regression-tested for interrupted investigations.

## Open quality gaps

1. Priority labels are not independently authored; broaden to unseen
   third-party-authored cross-domain cases and explicit false-alarm controls.
2. An optional-null field may be **intentional**. Its source branch is a
   prompt for input-contract validation, not a reason to claim a defect.
3. Exact-symbol semantics and citation-to-claim support require a distinct
   evidence correctness audit. Source file/line addressability is not enough.
4. Tests above use the offline baseline planner; run deliberately budgeted
   Gemini trials on frozen cases and report variability and model calls
   separately, with no silent fallbacks or hidden relabeling.
