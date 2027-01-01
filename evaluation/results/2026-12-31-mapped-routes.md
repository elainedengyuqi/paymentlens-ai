# Blind candidate benchmark v0.1 — after explicit route-role mapping

**Source:** [GitHub Actions #53070764630](https://github.com/elainedengyuqi/paymentlens-ai/actions/runs/53070764630)
**Run mode:** offline deterministic planner (0 model calls).
**Comparison reference:** [Frozen baseline before the route fix](2026-12-31-baseline.md).

| Metric | Original v0.1 | Same suite after explicit role map |
|---|---:|---:|
| Priority hidden-input TP | 1 | 2 |
| Priority hidden-input FP | 2 | 4 |
| Priority hidden-input FN | 1 | 0 |
| Micro recall | 50% | **100%** |
| Micro precision | 33% | **33%** |
| LLM calls | 0 | 0 |

## Case-level observed results

| Case | Predicted input candidates | Source-evaluated stop |
|---|---|---|
| vn-positive | cityCode, countryCode, currencyCode | FINISHED |
| vn-offroute | none | FINISHED |
| vn-unknown | none | FINISHED |
| refund-positive | currencyCode, regionCode, sellerSegment | FINISHED |
| refund-offroute | none | FINISHED |
| refund-unrelated | none | FINISHED |

**What changed:** `FeatureRouteApplicability` now accepts an explicit,
file-scoped interpretation of guard expressions as `market` and
`paymentType`. The refund fixture supplies `regionCode` and
`request.getActionType()` roles in `route-selectors.tsv`, separate from
benchmark hidden-input truth. The Agent does not see the expected
`sellerSegment` label. No dynamic routing or real deployment is verified.

**What did not improve:** both positive cases still include two normal
contextual inputs alongside the prioritized hidden prerequisite. Under
this intentionally strict *priority hidden-input* rubric they count as
false positives; they are not proven erroneous source facts.

The new Report V2 presentation prioritizes the candidate with an actual
source-observed potential null alternative. This improves **human review
order**, not the benchmark candidate-precision score. We must not relabel
normal inputs as defects or claim precision gains without a new benchmark
result.

## Important limitations

This is a very small, developer-authored fixture suite, not a true
independent blind multi-domain evaluation. The only source root outside
payments is a small synthetic refund workflow modeled for this test.
The percentages are not estimates of real-world defect detection. No
real Gemini calls were made for this comparison. Source-citation
correctness, severity judgments, prompt robustness, tokens and actual
API cost remain separate unmeasured goals.
