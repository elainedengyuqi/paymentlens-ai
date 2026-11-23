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
```

`ImpactFindingDemo` builds an evidence-backed markdown report from real static-analysis facts for the **fictional Vietnam IBFT name-validation case**. Its risk statement and open questions are supplied as explicitly labeled analyst context; they are not automatically deduced by an LLM.

For the full automated regression suite, see `.github/workflows/java-tests.yml`. The workflow also runs `PaymentLensRegressionTest`, `ArgumentFlowAnalyzerTest`, `EvidenceAggregatorTest`, and `EvidenceChainBuilderTest`.

## Planned, not implemented

- API contract/schema evidence and metadata lookup/mapping evidence.
- Natural-language BA requirements intake and evidence retrieval.
- LLM-assisted interpretation with citations and human review.
- A UI or service API (for example FastAPI); not part of the current Java MVP.

## Current limitations

- `FlowFact` endpoints are display labels, not a complete interprocedural object-identity model.
- Getter/receiver identity is not inferred from similar names or adjacent calls.
- Some paths may end without a reported reason if no further fact exists.
- There is no automatic proof that a modeled risk occurs in production.

The goal is evidence quality and interpretability, not maximizing a fabricated coverage score.
