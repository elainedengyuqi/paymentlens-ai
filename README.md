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
- LLM-assisted interpretation with citations and human review.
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
