# PaymentLens AI

A prototype of an evidence-backed payment impact analysis agent for business analysts.

## Problem

A payment API change can affect downstream routing, preprocessors, and configuration lookups across repositories. BA impact assessments should distinguish **code-confirmed dependencies**, **partial or unresolved origins**, and **business hypotheses**.

This repository is a fictional, self-contained demo, **not** production banking code or data.

## Implemented (Java 21 MVP)

- `RepositoryScanner`: scan Java source declarations.
- `DependencyGraphBuilder`: resolved method calls and field accesses using the JDK compiler API.
- `ArgumentFlowAnalyzer`: evidence facts for field returns, parameter-to-field writes, local origins, argument bindings, and string concatenation.
- `EvidenceAggregator`: group evidence by exact source location; it does not infer data flow.
- `EvidenceChainBuilder`: connect `FlowFact` edges by exact full symbol-label equality. Each chain keeps the weakest hop status.
- `ImpactFindingBuilder`: format completed downstream chains for BA readers while keeping analyst-authored risk hypotheses and open questions separate from proven code facts.
- `RequirementImpactAnalyzer` and `RequirementImpactCli`: accept a text requirement and, **only for the explicitly recognized fictional VN IBFT name-validation scenario**, select exact existing code evidence to produce a finding. Unsupported requirements and missing evidence fail closed; this is deterministic routing, **not** general natural-language understanding or LLM retrieval.
- `RequirementEvidenceRetriever` and `EvidenceRetrievalCli`: retrieve relevant candidate AST-derived flow facts, method calls and field accesses from business-source repositories for arbitrary requirement text using exact normalized word overlap. These **candidate hits do not establish impact or provenance**.
- `AutomaticEvidencePathFinder` and `AutomaticEvidencePathCli`: use lexical FlowFact hits as source seeds and traverse actual exact-label FlowFact edges to discover bounded multi-hop candidate paths. Non-flow graph hits are never linked as values; candidate path statuses are not business impact conclusions.

### Evidence confidence

`CONFIRMED`, `PARTIAL`, and `UNRESOLVED` describe individual code-flow evidence and downstream paths. **A confirmed downstream path does not prove the original field's provenance.** For the VN demo, the local `cityCode` in `PaymentOrchestrator.processPayment` can be traced to `NameValidationConfig`'s `Map.get(key)` through five confirmed hops, while the origin of that local remains partial. The `DebtorAgent.cityCode` field-to-lookup chain is **not** established.

The simulated VN preprocessor prints a message and returns when configuration is unavailable. It is not an actual payment transaction state machine or real NAPAS integration.

## Run with JDK 21

From the repository root:

```bash
mkdir -p out
find repositories -type f -name '*.java' -print0 | xargs -0 javac -d out

java --add-modules jdk.compiler -cp out com.paymentlens.demo.RealCityCodeChainTest
java --add-modules jdk.compiler -cp out com.paymentlens.demo.ImpactFindingBuilderTest
java --add-modules jdk.compiler -cp out com.paymentlens.demo.ImpactFindingDemo
java --add-modules jdk.compiler -cp out com.paymentlens.demo.RequirementImpactCli "We are introducing VN IBFT Name Validation. Identify impacted components."
java --add-modules jdk.compiler -cp out com.paymentlens.demo.RequirementImpactAnalyzerTest
java --add-modules jdk.compiler -cp out com.paymentlens.demo.RequirementEvidenceRetrieverTest
java --add-modules jdk.compiler -cp out com.paymentlens.demo.EvidenceRetrievalCli "Change cityCode validation in payment API"
java --add-modules jdk.compiler -cp out com.paymentlens.demo.AutomaticEvidencePathFinderTest
java --add-modules jdk.compiler -cp out com.paymentlens.demo.AutomaticEvidencePathCli "Trace city code in name validation"
```

`ImpactFindingDemo` builds an evidence-backed markdown report from real static-analysis facts for the **fictional Vietnam IBFT name-validation case**. Its risk statement and open questions are supplied as explicitly labeled analyst context; they are not automatically deduced by an LLM.

For the full automated regression suite, see `.github/workflows/java-tests.yml`. The workflow also runs `PaymentLensRegressionTest`, `ArgumentFlowAnalyzerTest`, `EvidenceAggregatorTest`, and `EvidenceChainBuilderTest`.

## Planned, not implemented

- API contract/schema evidence and metadata lookup/mapping evidence.
- Generalizable natural-language BA requirement understanding and automatically justified impact findings beyond the one explicit deterministic scenario. Lexical retrieval and seed-based evidence path discovery are implemented, but semantic retrieval, meaningful business sink selection, and arbitrary impact findings are not.
- Production-grade LLM interpretation and evaluated citation semantics; an **optional experimental** API explanation workflow is available, but has not been validated against a live model or independently verified for semantic accuracy.
- Hosted service, deployment, authentication and multi-user support. A **local-only Java HTTP demo** is now provided, but FastAPI or a production API is not implemented.

## Current limitations

- `FlowFact` endpoints are display labels, not a complete interprocedural object-identity model.
- Getter/receiver identity is not inferred from similar names or adjacent calls.
- Some paths may end without a reported reason if no further fact exists.
- There is no automatic proof that a modeled risk occurs in production.

The goal is evidence quality and interpretability, not maximizing a fabricated coverage score.

## Requirement intake MVP boundaries

The requirement text is currently used to recognize **one** supported scenario (Vietnam/VN IBFT name validation). This is a narrow rule-based scenario selector, not an open-domain agent. Matched requirements use the existing source-grounded cityCode-to-CMS five-hop evidence path; business hypotheses and open questions come from an explicit curated scenario template. For unrelated or ambiguous requirements, no findings are returned. The Java CLI exits with a nonzero code for unsupported input or missing code evidence.

The requirement text is not an instruction for the analyzer to alter source files, and does not prove the original API field provenance or production behavior.

## Generic candidate evidence retrieval (phase 4)

`EvidenceRetrievalCli` accepts requirements that need not match the VN name-validation scenario. It collects Java evidence from `ArgumentFlowAnalyzer` and `DependencyGraphBuilder`, skips analyzer/demo source files, splits CamelCase and snake_case, and ranks individual facts using exact normalized word overlap. Hits include original evidence types, file/line, and matched query terms. It returns **candidate code locations**, not a business impact finding, and the presence of multiple hits does not prove they are connected. When nothing matches it reports zero candidates instead of inventing a relationship.

This is deliberately lexical and bounded (maximum 20 results). Business synonyms, ISO 20022 field semantics, contract evidence, metadata evidence, semantic search and full interprocedural provenance remain future work.

## Automatic evidence paths (phase 5 initial MVP)

`AutomaticEvidencePathCli` runs lexical retrieval, uses matching **FlowFact origin** labels as starting points, then follows only exact `origin == previous destination` links across the **complete** analyzed fact set. No inferred getter/receiver association or similarity-based relationship is allowed. It displays each discovered multi-hop candidate with source lines, weakest hop status, and why traversal stopped (no further evidence, null destination, cycle, or depth limit). It caps path length and reported results.

**Important:** a discovered chain is only a candidate path through known static facts. It is **not** proof of end-to-end original field provenance, a confirmed business impact, or production runtime behavior. Relevance scores only select seeds; call/field matches do not become FlowFact edges. Arbitrary requirements do not yet generate business Impact Findings. The original VN-specific impact workflow remains separate.

## Run the local interactive web demo (Phase 6 UI prototype)

Requires JDK 21. From the repository root, compile and run:

```bash
mkdir -p out
find repositories -type f -name '*.java' -print0 | xargs -0 javac -d out
java --add-modules jdk.compiler,jdk.httpserver -cp out com.paymentlens.demo.PaymentLensWebServer
```

Then open **http://127.0.0.1:8080/** in your browser. Press Ctrl+C in the terminal to stop it. To select a different port, append the port number after the Java class name. The server binds only to the loopback interface; it is not hosted on GitHub or reachable from other computers.

**What the UI really does:** the local Java server analyzes the fictional repository Java files at startup, then accepts a text requirement. The existing explicitly supported VN IBFT name-validation case returns an evidence-backed Impact Finding with predefined analyst risk hypotheses. Other requirements return lexical candidate facts and bounded multi-hop evidence paths, *not* a completed business impact assessment. Results are read-only. There is no LLM, external API, production payment connection, or automated code modification. The page uses the actual Java analyzer, not hardcoded results.

The HTTP server is for local demonstration and testing, **not production deployment**. It includes a basic loopback binding and input byte limit, but no account management, persistence, advanced request rate controls or security review. Run it only on trusted local demo code. The GitHub Actions workflow runs an actual HTTP end-to-end test via `PaymentLensWebServerTest`.

## BA-friendly evidence report presentation

The local browser UI now presents supported VN name-validation reports as a BA-oriented summary:
- Downstream hop count and path evidence status, **separate** from original API field provenance.
- Component stages derived only from actual source-file names in the confirmed downstream path.
- The analyst-authored risk hypothesis and human-validation questions, explicitly labelled.
- Expandable per-hop source locations, partial incoming evidence, and complete original Markdown.

The browser parser in `web/report.js` is deliberately presentation-only. It does not infer technical links or rewrite confidence levels. If the Java report changes shape, contains inconsistent hop status, or asserts established API-source provenance, it shows the original text instead of a potentially misleading summary. Other requirements continue to display exploratory code evidence rather than a confirmed impact finding.

Run `node web/report.test.js` to test report parsing and fallback behavior. Java HTTP integration tests also validate that the local server serves the formatter.

## Optional AI interpretation MVP (Phase 7, experimental)

The local UI now has two **separate** user actions:

1. **Analyze code evidence** runs the existing local Java static analyzers and returns the evidence report. No external API is called.
2. **Ask AI to interpret evidence** is an explicit, user-initiated call using the OpenAI Responses API. The server sends the user requirement and up to 12 compact, lexically retrieved Java evidence records (type, file/line, code labels), **not the whole repository**. The request sets `store:false`. It does not automatically edit or run code. This is experimental model-assisted explanation, **not a verified business impact** or full autonomous agent.

**AI is OFF by default.** To opt in for fictional or authorized source data only, set the following variables in a private terminal (never commit your key to git):

```bash
export PAYMENTLENS_LLM_ENABLED=true
export OPENAI_MODEL=your-accessible-openai-model
# In your own terminal, securely set OPENAI_API_KEY to an API key from your OpenAI API account.
# Do not paste the value into a chat, screenshot, README, commit or repo.
java --add-modules jdk.compiler,jdk.httpserver -cp out com.paymentlens.demo.PaymentLensWebServer
```

The API key is read only on the Java server; it is never sent to the browser. The application does not manage API billing. ChatGPT subscriptions do not include API usage; API usage may incur separate charges. An API key and network connectivity are needed to exercise the real model end-to-end. CI tests use a fake model and do not call OpenAI.

**Evidence guardrails:** The prompt treats the request and code as untrusted input, and asks for a constrained line format: requirement summary; interpretations tied to E1..E12 code anchors; explicitly unverified risk hypotheses; and human review questions. Java rejects unknown evidence IDs, extra lines and incomplete output; successful citations verify only that the source record exists. They **do not** prove that the model interpretation is accurate. Human review remains mandatory, and the system never promotes the AI text to `CONFIRMED` dataflow or business impact.

If the API is disabled, returns an error, or produces an invalid response, the original local evidence analysis remains available. Avoid sending confidential banking/customer data, credentials, company-private source code, or regulated information to an external model without authorization. This tool uses fictional demo data and does not implement enterprise data governance, redaction, authentication or independent fact verification.

Technical implementation: `LlmEvidenceAssistant` uses the Responses API with `store:false`, a bounded request, fixed model name from `OPENAI_MODEL`, timeout and strict evidence-ID parsing. `SimpleJson` is a small dependency-free JSON reader for the API response; `LlmEvidenceAssistantTest` covers the parsing and validation offline. This first stage **does not yet use an LLM to choose retrieval search terms**; lexical retrieval is still deterministic and can miss related files. Future phases can add schema-guided requirement decomposition, evidence-aware retrieval and adversarial evaluations.

## Feature-seeded prerequisite exploration (first read-only slice)

The new `FeaturePrerequisiteCli` starts from **lexical story-to-code candidates**, then inspects a bounded neighborhood of **resolved, in-source Java method calls** in both directions. It lists actual local parameter origins and argument bindings as *inputs worth investigating*, including inputs not explicitly named in the story. It does **not** establish feature-specific runtime applicability or prove a missing prerequisite. There is no new LLM agent or comprehensive repository search yet.

Run from the repository root after compiling:

```bash
java --add-modules jdk.compiler -cp out com.paymentlens.demo.FeaturePrerequisiteCli \
  "Introduce beneficiary name validation for VN IBFT payments"

# Analyze a separate, authorized Java source directory:
java --add-modules jdk.compiler -cp out com.paymentlens.demo.FeaturePrerequisiteCli \
  --root ../java-inventory-manager "Investigate low stock alerts"
```

The VN input deliberately does not mention `city` or `cityCode`. The first validation goal is to **surface source-backed candidate inputs**, not to automatically call any one of them a blocker. The report records evidence file/line and explicitly labels unknown upstream provenance, dynamic routing, and unavailable repositories as limits. Traversal uses a maximum of 8 seed methods, 5 edges, 80 examined methods, and 30 output inputs. The existing VN-specific validated impact finding is unchanged.

**Next slices:** verify actual feature applicability from routing/configuration evidence; investigate upstream provenance and failed prerequisite conditions; add fact-to-claim validation and explicit repository-access coverage. Compare against a general coding agent and include negative cases before claiming improved gap detection.

### Directional call-path review and source anchors

The `FeaturePrerequisiteCli` now appends an **evidence review** to the original raw input-candidate report. It groups repeated evidence by **exact input name**, verifies that the cited source line exists inside the explicitly selected local root, and distinguishes:

- `SEED_METHOD`: the method itself appeared as a lexical search seed;
- `RESOLVED_FORWARD_CALL_PATH`: a sequence of resolved Java calls connects a search seed to the method;
- `CONTEXT_NEIGHBORHOOD_ONLY`: discovered via the earlier bidirectional neighborhood but **not** forward-reachable from a seed in this bounded search.

Each reported forward call edge keeps its actual source file and line. This avoids treating an unrelated **sibling caller** of a shared utility as if it were in the feature's forward call chain. Input names are deliberately not guessed to be equivalent (for example, `city` and `cityCode` remain separate names despite their potential data-flow relation).

The review **does not yet validate real feature entry points, market-specific routing, conditional execution, mandatory inputs, source-to-sink provenance, or runtime configuration**. A source-line match checks anchor existence, not semantic truth. Top lexical hits are still capped at 20, forward exploration at 6 hops/200 methods; neither is a completeness percentage. Next: feature entry/applicability evidence, upstream provenance, and grounded prerequisite assessments with negative controls.

### Connected flow from an unmentioned input (next investigation slice)

`FeatureFlowContext` appends a bounded example of a **real multi-hop FlowFact chain per exact input name** to the existing exploratory CLI. Paths are created ONLY when the analyzer's **complete origin and destination symbol labels** match; similar field names or neighboring method calls do not create data-flow links. A real `cityCode` parameter can therefore be linked to a differently named `city` parameter when the Java argument-binding fact proves that exact call position.

This is a *code-dependency chain*, not proof of runtime feature applicability, mandatory fields, original request provenance or a bug. `LOCAL_ORIGIN` for a string concatenation means an input **contributes to** the composite key; it is **not** value identity. The weakest flow status is preserved. Search remains lexical (20 hits) and exploration is bounded (8 hops / 300 visits per input symbol / 12 candidate symbols per input name); results are **examples, not a completeness claim**.

Follow-up: feature-specific entry/routing verification, configuration availability and negative cases where a shared method does *not* apply to the requested market. The existing VN-specific impact workflow stays separate.

### Conditional guard inspection on discovered flow paths

The CLI now adds **Conditional guard evidence (exploratory)**. The analyzer uses the JDK compiler AST to locate `if` conditions in methods appearing on exact-symbol input-flow chains. It reports referenced method parameters, source locations, and explicit return/throw when it is the final statement of a `then` branch.

This helps distinguish an input merely being passed to a method from **code that checks the input and takes a conditional exit**. For the fictional VN demo, source investigation can show a guard checking the configuration-lookup parameters and returning `Optional.empty()`, as well as a separate preprocessor guard with a method return when the optional result is empty. This stage does **not** prove that a particular feature runtime route exercises those branches, that an input is absent, that the branches form a proven cross-method outcome, or that the software has a defect.

The inspector does not analyze guards nested in lambdas, does not infer full branch semantics, and does not validate production metadata/configuration. If a relevant feature route is not evidenced, applicability remains **UNVERIFIED**. Evidence of real execution or authorization to read downstream services must be supplied separately. This review makes no claim of complete repository coverage.

### Declared market/payment-type route evidence (feature applicability slice)

The **fictional** PaymentOrchestrator now explicitly gates the name-validation
preprocessor behind a simple source-level predicate:
`"VN".equals(countryCode) && "IBFT".equals(request.getPaymentType())`.
The fictional PaymentRequest has
a `paymentType` field. Existing VN tests set `IBFT`; new negative controls
cover PH IBFT and VN BATCH, which must not run the VN-specific preprocessor.

The exploratory CLI can inspect a **declared positive route guard** enclosing
a call to a method already present on a discovered input-flow path. The limited
AST recognizer accepts **only** conjunctions of literal-string `.equals()`
checks using a tiny, explicit selector vocabulary (`countryCode`,
`request.getPaymentType()`, etc). Unknown or complex predicates **do not**
produce a false applicable/non-applicable verdict. No markets, payment types,
or hidden input names are hardcoded in the route analyzer.

Example (after compiling):

```bash
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeaturePrerequisiteCli \
  --market VN --payment-type IBFT \
  "Introduce beneficiary name validation for VN IBFT payments"

java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeaturePrerequisiteCli \
  --market PH --payment-type IBFT \
  "Introduce beneficiary name validation for PH IBFT payments"
```

The new **Feature route applicability — declared code guards** section reports
`MATCHED_DECLARED_ROUTE`, `NOT_MATCHED_DECLARED_ROUTE`, or `UNEVALUATED`
alongside the actual guard's file, line, predicate, target method, and
comparison literals. If explicit market/payment-type context is missing, no
match is claimed merely because a story mentioned a market.

**Interpretation boundary:** a match only establishes that the supplied
feature selector values satisfy this **specific local source-code predicate**.
It does not prove real deployment routing, other possible routes, feature
flags, runtime configuration or upstream provenance. A negative result means
this guarded branch would not be selected for these inputs; it is **not** a
claim that the feature has no dependencies across all systems. For genuine
services, more complex conditional and configuration evidence must be
supported explicitly and independently verified.

### Feature Readiness triage — route-aware review candidates

The CLI now appends a focused `Feature Readiness — prerequisite triage` section after its audit-oriented raw evidence. This combines **three independently derived** code facts:

1. A multi-hop, **exact-symbol** input-flow path;
2. An AST `if` guard on a parameter in that same flow, with an explicit `return` or `throw` as its positive branch's final statement;
3. An observed source-level market/type route guard around a method on the same flow.

Only a `MATCHED_DECLARED_ROUTE` promotes the joined code facts into **REVIEW_DECLARED_ROUTE** (a human-checkable *potential* prerequisite, **not** a defect). A `NOT_MATCHED_DECLARED_ROUTE` produces **NOT_SELECTED_IN_DECLARED_BRANCH**, keeps the original audit facts, and **does not** raise a VN-specific issue for PH IBFT. Missing/unevaluable feature selectors produce **ROUTE_CONTEXT_UNVERIFIED** and are never promoted.

This stage contains **no named payment-market, CityCode or specific-business-rule checks**. The triage is intentionally conservative: simple declared route matches do not prove full runtime reachability, production configuration, successful/unsuccessful value population, or the absence of other routes. The `if` return/throw is only syntactic evidence; semantic and cross-method consequences still require investigation. No findings does **not** imply a safe feature. CI includes VN-positive, PH-negative, missing-feature-context and unrelated-same-named-parameter controls.

Next: validate user-input provenance and configuration availability for applicable routes; independently compare prerequisite discovery with a general AI coding agent before claiming product differentiation.

### Prerequisite Verification MVP: upstream provenance and observed config source

The exploratory `FeaturePrerequisiteCli` now appends two further read-only
sections after **Feature Readiness — prerequisite triage**:

- **Prerequisite input provenance — reverse investigation**: for inputs selected
  by a **matched declared route**, follow `FlowFact.destination → origin`
  backwards using **exact full symbol labels**. Retain all evidence statuses,
  show validated source line snippets, flag syntactic `null` alternatives
  as **POSSIBLE_NULL_ALTERNATIVE**, and separately mark partial getter/call
  origins or untraced boundaries. The report never promotes an incomplete
  getter-to-field chain to CONFIRMED or equates a possible null branch with a
  missing real-world field. Traversal is bounded at 12 hops, 12 branches and
  180 visits per input.
- **Configuration evidence — source snapshot**: for a `Map.get` call linked
  by a route-selected exact-symbol flow path, resolve the **Map field symbol**
  with the Java compiler AST. Then show **literal-string Map.put keys** and
  value expressions written to precisely that field. Two maps with the same
  field name in different Java classes do not get conflated. These are
  *source-code examples*, **not live CMS or complete environment configuration**.

Run with explicit feature selectors from the repository root:

```bash
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeaturePrerequisiteCli \
  --market VN --payment-type IBFT \
  "Introduce beneficiary name validation for VN IBFT payments"

java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeaturePrerequisiteCli \
  --market PH --payment-type IBFT \
  "Introduce beneficiary name validation for PH IBFT payments"
```

For the fictional VN example, the program is expected to show the
potential-null alternative originating in `PaymentOrchestrator` and the
literal `VN|HANOI|VND` / `VN|HCMC|VND` config writes in the same map as
the lookup. The generic analysis does not contain special cases for VN,
CityCode or the example config keys.

**Key limits:** the tool does NOT yet prove full original API provenance;
the upstream getter receiver is still partial. It does not prove production
routing, whether a given request actually has an empty city, whether all
effective configuration records exist, or whether the guarded return causes
a real incident. A PH nonmatch should suppress VN-specific prerequisite
verification, not delete the underlying audit evidence or claim all PH
routes are safe.

This is a *read-only evidence and uncertainty* improvement, not the final
AI multi-round feature investigation or a completeness guarantee. Next:
cross-method return/condition propagation and richer routing/config inputs,
then compare discovery precision/recall to a general coding agent on blinded
positive and negative examples.


## MVP 2 — Bounded Feature Investigation (experimental)

This layer reuses the existing Java analyzers and introduces an evidence-ID-based,
bounded investigation loop. Source-derived findings are **not** proof of runtime
readiness, actual request values, a complete deployment configuration or defects.

Compile and run the deterministic baseline (no API key or LLM required):

```bash
mkdir -p out
find repositories -name '*.java' -type f -print0 | xargs -0 javac -d out
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeatureInvestigationAgentTest
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeatureInvestigationIntegrationTest
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeatureInvestigationCli \
  --market VN --payment-type IBFT \
  "Introduce beneficiary name validation for VN IBFT payments"
```

To let an LLM select the next **allowlisted, read-only** action, run with
`--ai` and set `OPENAI_API_KEY` and `OPENAI_MODEL` on your own
machine; the key stays server-side. The deterministic baseline runs a
predefined sequence of checks over the **discovered evidence IDs**, not an
LLM-controlled investigation. It is the repeatable integration baseline.

Each potential prerequisite is paired with an exact-symbol binding: the tool
adapter rejects name-only fallback. The agent maintains an evidence ledger,
action history, unknowns, limits and attempted counterevidence checks. A
`FINISHED` investigation means **the bounded action loop stopped**, not
"feature ready". Missing upstream data, unobserved config or an unsupported
route must remain UNKNOWN.

Tool outcomes distinguish FOUND, NO_RESULT, INCONCLUSIVE (check executed but cannot establish a verdict), and UNKNOWN (no supported tool result). Source-only counterevidence typically ends INCONCLUSIVE, without a misleading "incomplete tool coverage" warning. An unavailable countercheck remains outstanding. The CLI explicitly reports readiness as NOT DETERMINED.\n\nThe fictional VN positive case and PH/unknown-route negative controls are
tested offline. Live deployment config, full external repo coverage, real AI
planning reliability and comparison with a generic coding agent remain
future evaluation work.


### Finding-driven investigation planner (MVP 2.1)

The LLM planner now receives an **available-step agenda per source-backed candidate**,
including its exact-symbol evidence ID, the relevant source location, the current
question, action history, tool outcomes and remaining unknowns. It chooses one of
the offered actions and records its reason with the resulting tool outcome.
Model output cannot create new code facts, route candidates or tool targets.

Agent progress is based on **distinct completed source investigations**,
not just the number of newly deduplicated evidence facts. Several route or
configuration checks may legitimately reuse the same source evidence while
covering different candidate inputs. Such `FOUND`, `NO_RESULT`, or
`INCONCLUSIVE` steps must not produce `STALLED`. Consecutive `UNKNOWN`
(tool unavailable/unsupported) results still activate the bounded stall
guard. This distinction is covered by `FeatureInvestigationAgentTest`.

The agenda is recalculated after every tool result. It permits dependency,
route, upstream and configuration checks in whichever order the model chooses;
a counterevidence check becomes available only after the four evidence
investigations have been attempted. FINISH is offered only after all candidate
counterchecks have been attempted (or when there were no candidate findings).
This is a **bounded, audited investigation**, not free-form code execution.
An unavailable countercheck remains incomplete, and FINISHED does not mean
feature readiness.

Offline integration test (a mock model deliberately chooses a different tool
order from the deterministic baseline):

```bash
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FindingDrivenInvestigationTest
```

Optional real model planning (requires a valid API key and an accessible model;
never put credentials in a public repository):

```bash
export OPENAI_MODEL="your-accessible-model"
# Set OPENAI_API_KEY securely in your own terminal, then run:
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeatureInvestigationCli \
  --ai --market VN --payment-type IBFT \
  "Introduce beneficiary name validation for VN IBFT payments"
```

The feature selectors are **currently supplied explicitly**; neither the model
nor the source analyzer verifies actual production routing. Model reliability,
investigation cost, prompt-injection resistance and comparison with a generic
coding agent require further blind evaluation. No real LLM call runs in CI.

### Recovering from an invalid LLM planner choice

A late multi-round model reply may pick a step no longer in `AVAILABLE STEPS`
or violate the required one-line protocol. The planner rejects that reply,
makes **one** corrective retry and still enforces the exact-symbol agenda.
If both replies are invalid, the next allowed step runs as a visibly labeled
**PLANNER_FALLBACK**, never represented as an autonomous model decision.
A successfully corrected selection is labeled **MODEL_RETRY_ACCEPTED**.
Both are counted in the CLI's `LLM decision reliability` section.

Transport/API errors (for example HTTP 429) still stop with `PLANNER_ERROR`
and a safe error category; these are not converted into deterministic steps.
When `FINISH` is the only remaining choice no extra LLM call is required.
This protects progress and traceability, NOT actual runtime readiness.

Offline regression of an invalid model selection after 14 steps:

```bash
java -cp out com.paymentlens.demo.PlannerRecoveryTest
```


### MVP 2.2 — blind evaluation baseline

An isolated-label **candidate benchmark** now compares the existing VN IBFT
sample with a small separate refund manual-review fixture and negative
route/unknown-route/unrelated controls. It reports micro priority-hidden-input
precision/recall, false positives, missing inputs, stop states, tool actions
and logical model calls. This is a starting baseline, **not** a validated
cross-domain reliability claim. No labels are sent to the LLM.

Run `java --add-modules jdk.compiler -cp out com.paymentlens.demo.BlindEvaluationCli`
after compilation, or use `--ai --case refund-positive` with a configured
Gemini provider for one real-model held-out-domain trial. Details, metrics,
limitations and the planned report/UI readiness gates are in
[`evaluation/README.md`](evaluation/README.md).

**Agent Demo V2 is now integrated into the local Web UI.** The new
`/api/investigate` endpoint runs the actual bounded investigation using a
deterministic source-only planner by default, or Gemini/OpenAI if explicitly
enabled. It renders structured Report V2 JSON with **two deliberately distinct
attention tiers**: **First to verify** (a source-backed possible-null upstream
alternative warrants checking the input contract) and **Keep in view**
(related inputs without a comparable source-observed null branch; folded into
one optional contextual list). The leading card gives a concrete validation
action and evidence anchor, while raw action counts, source records, unknowns
and technical audit history stay behind disclosures. This is **evidence-based
review order, NOT business severity or proven defect classification**.
Nothing is silently dropped from the JSON export. The legacy static evidence explorer remains available
under an optional collapsible section.

The UI offers **two allowlisted fictional repository sets**: the VN payments
workflow and the separately evaluated US refunds fixture. Refund source route
semantics are supplied through an explicit file-scoped `route-selectors.tsv`
mapping, rather than inventing selector roles. The server binds only to
`127.0.0.1`; no hosting, multi-tenant authorization, runtime deployment
certification, or live repository onboarding is claimed.

From the repository root, compile and start the local server:

```bash
mkdir -p out
find repositories -name '*.java' -type f -print0 | xargs -0 javac -d out

# Offline Agent demo — no API key required:
java --add-modules jdk.compiler,jdk.httpserver -cp out   com.paymentlens.demo.PaymentLensWebServer
# Open http://127.0.0.1:8080
```

For optional LLM planning, securely configure `GEMINI_API_KEY`,
`PAYMENTLENS_LLM_PROVIDER=gemini`, `GEMINI_MODEL` and
`PAYMENTLENS_LLM_ENABLED=true` **before** starting the server. Each
investigation can make many model decisions; usage limits and costs may apply.
The browser never receives the API key. For a machine-readable CLI result use
`FeatureInvestigationCli --json`; the original verbose Markdown audit format
remains the default.

**Current gaps:** first benchmark is small; hidden-input priority precision
is still weak, despite improved recall after explicit route mappings. Report
priorities are source-derived review hints, not severity predictions. A true
live progress stream, pause/cancel server execution, independently labeled
cross-domain benchmark, source citation verification, and browser visual QA
remain follow-up work.

### Gemini / OpenAI model provider selection

Both the feature investigation CLI (`--ai`) and the local Web UI's opt-in
**Ask AI to interpret evidence** now use one server-side provider selector.

**Switch to Google Gemini** (no OpenAI API credits required):

```bash
export PAYMENTLENS_LLM_PROVIDER=gemini
export GEMINI_MODEL=gemini-3.8-flash
# Securely load GEMINI_API_KEY into this terminal; do not paste it in Git or chat.
# For the local Web AI interpretation button only:
export PAYMENTLENS_LLM_ENABLED=true

# CLI: evidence-grounded investigation agent (same deterministic Java tools)
java --add-modules jdk.compiler -cp out \
  com.paymentlens.demo.FeatureInvestigationCli \
  --ai --market VN --payment-type IBFT \
  "Introduce beneficiary name validation for VN IBFT payments"

# Optional local browser UI (independent explanation workflow)
java --add-modules jdk.compiler,jdk.httpserver -cp out \
  com.paymentlens.demo.PaymentLensWebServer
```

Gemini key name: `GEMINI_API_KEY`, model name: `GEMINI_MODEL` (defaults to
`gemini-3.8-flash` when the provider is `gemini`). Supported provider values:
`gemini` or `openai`. Omitted `PAYMENTLENS_LLM_PROVIDER` defaults to
`openai` for backward compatibility and requires `OPENAI_API_KEY` and
`OPENAI_MODEL`. A Google API key is **not** interchangeable with an OpenAI key.

Gemini uses `POST /v1beta/models/{model}:generateContent` with
`x-goog-api-key`, JSON `systemInstruction`, `contents`, and bounded output
tokens. Responses must complete normally; token-truncated and blocked
responses are rejected. Provider HTTP error categories are strictly
allowlisted, no free-form server error text or keys are printed, and quota
errors are not retried. **Gemini HTTP 503 UNAVAILABLE**, which Google
documents as temporary serving overload, receives **at most one** transparent
retry with a short jittered backoff. The retry is printed to stderr; a second
503 stops with PLANNER_ERROR rather than silently switching models. This can
result in two Gemini requests for one logical model decision (and may count
toward your usage limits). HTTP 401, 403 and 429 do not trigger this retry.
An explicit model-selection retry remains limited to one for invalid replies.
Both AI paths still submit limited, authorized source evidence to the
selected external provider.

**Free-tier eligibility / supported model access / rate limits depend on the
Google AI Studio project and are not guaranteed** just by possessing a key.
We do not call Gemini in CI. Run offline contract checks with:

```bash
java --add-modules jdk.httpserver -cp out \
  com.paymentlens.demo.GeminiGenerateContentClientTest
```

Official docs: https://ai.google.dev/api/generate-content and
https://ai.google.dev/gemini-api/docs/models .

