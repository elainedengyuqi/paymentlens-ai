package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.FeatureFlowContext.ConnectedPath;
import com.paymentlens.demo.FeatureGuardEvidence.BranchEffect;
import com.paymentlens.demo.FeatureGuardEvidence.Guard;
import com.paymentlens.demo.FeatureRouteApplicability.Match;
import com.paymentlens.demo.FeatureRouteApplicability.RouteEvidence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Evidence-only, feature-gated prerequisite triage.
 *
 * A candidate becomes worth reviewing ONLY when three facts can be joined:
 *   (1) an exact-symbol multi-hop input flow,
 *   (2) an if-guard referencing a parameter on that same flow, with an
 *       explicit return/throw in the then-branch,
 *   (3) a declared route guard around a method ON that flow.
 *
 * This is NOT a defect classifier, a runtime reachability proof, or an
 * assertion that any input is absent. An unmatched route suppresses the
 * candidate for that observed branch only, never for every possible route.
 */
public final class FeatureReadinessTriage {
    public enum Status {
        REVIEW_DECLARED_ROUTE,
        NOT_SELECTED_IN_DECLARED_BRANCH,
        ROUTE_CONTEXT_UNVERIFIED
    }

    public record Finding(Guard guard, RouteEvidence route, List<ConnectedPath> inputPaths,
                          Status status) {
        public Finding { inputPaths = List.copyOf(inputPaths); }
        public List<String> inputNames() {
            return inputPaths.stream().map(ConnectedPath::inputName).distinct().sorted().toList();
        }
    }

    public record Review(List<Finding> findings, boolean incompleteExploration) {
        public Review { findings = List.copyOf(findings); }
        public long reviewCount() {
            return findings.stream().filter(f -> f.status() == Status.REVIEW_DECLARED_ROUTE).count();
        }
        public long suppressedCount() {
            return findings.stream().filter(
                f -> f.status() == Status.NOT_SELECTED_IN_DECLARED_BRANCH).count();
        }
        public long unverifiedCount() {
            return findings.stream().filter(
                f -> f.status() == Status.ROUTE_CONTEXT_UNVERIFIED).count();
        }
    }

    private FeatureReadinessTriage() {}

    public static Review evaluate(FeatureFlowContext.Context flows,
                                  FeatureGuardEvidence.Review guards,
                                  FeatureRouteApplicability.Review routes) {
        if (flows == null || guards == null || routes == null)
            throw new IllegalArgumentException("Flow, guard and route evidence are required");

        List<Finding> result = new ArrayList<>();
        for (RouteEvidence route : routes.routes()) {
            for (Guard guard : guards.guards()) {
                // OTHER includes ordinary if/else logic, not explicit early exit evidence.
                if (guard.thenBranchEffect() == BranchEffect.OTHER
                    || guard.referencedParameters().isEmpty()) continue;

                List<ConnectedPath> supported = new ArrayList<>();
                for (ConnectedPath path : flows.paths()) {
                    if (!pathContainsMethod(path, route.targetMethod())) continue;
                    if (!pathContainsGuardParameter(path, guard)) continue;
                    supported.add(path);
                }
                if (supported.isEmpty()) continue;
                supported.sort(Comparator.comparing(ConnectedPath::inputName));
                Status status = switch (route.match()) {
                    case MATCHED_DECLARED_ROUTE -> Status.REVIEW_DECLARED_ROUTE;
                    case NOT_MATCHED_DECLARED_ROUTE -> Status.NOT_SELECTED_IN_DECLARED_BRANCH;
                    case UNEVALUATED -> Status.ROUTE_CONTEXT_UNVERIFIED;
                };
                result.add(new Finding(guard, route, supported, status));
            }
        }
        result.sort(Comparator.comparing((Finding f) -> f.status().ordinal())
            .thenComparing(f -> f.guard().file())
            .thenComparingLong(f -> f.guard().line())
            .thenComparing(f -> f.route().file())
            .thenComparingLong(f -> f.route().line()));
        return new Review(result, flows.truncated());
    }

    private static boolean pathContainsMethod(ConnectedPath path, String methodKey) {
        for (FlowFact fact : path.hops()) {
            if (methodKey.equals(fact.enclosingClass() + "#" + fact.enclosingMethod()))
                return true;
        }
        return false;
    }

    private static boolean pathContainsGuardParameter(ConnectedPath path, Guard guard) {
        for (FlowFact fact : path.hops()) {
            if (isGuardParameter(fact.origin(), guard)
                || isGuardParameter(fact.destination(), guard)) return true;
        }
        return false;
    }

    private static boolean isGuardParameter(String symbol, Guard guard) {
        if (symbol == null) return false;
        String prefix = "parameter " + guard.method() + "#";
        if (!symbol.startsWith(prefix)) return false;
        int last = symbol.lastIndexOf('#');
        return last >= prefix.length()
            && guard.referencedParameters().contains(symbol.substring(last + 1));
    }

    public static String toMarkdown(Review review,
                                    FeatureRouteApplicability.FeatureContext context) {
        StringBuilder out = new StringBuilder("# Feature Readiness — prerequisite triage\n\n")
            .append("**Feature context:** market=")
            .append(context == null ? "(unknown)" : context.market())
            .append(", payment type=")
            .append(context == null ? "(unknown)" : context.paymentType())
            .append("\n\n")
            .append("**Declared-branch review candidates:** ").append(review.reviewCount())
            .append(" | **Excluded for identified branch:** ").append(review.suppressedCount())
            .append(" | **Unevaluated route context:** ").append(review.unverifiedCount())
            .append(" | **Flow exploration truncated:** ").append(review.incompleteExploration())
            .append("\n\n");

        if (review.reviewCount() == 0) {
            out.append("No feature-applicable prerequisite has been promoted to the review list ")
                .append("using the currently supported, local route evidence. ")
                .append("This is **NOT** a clean bill of health.\n\n");
        }
        for (Finding item : review.findings()) {
            if (item.status() != Status.REVIEW_DECLARED_ROUTE) continue;
            out.append("## Review required: conditionally guarded inputs\n\n")
                .append("**Status:** REVIEW_DECLARED_ROUTE — potential prerequisite to verify, ")
                .append("not a confirmed defect or missing field.\n\n")
                .append("- Inputs with exact-symbol evidence: ");
            appendInputs(out, item);
            out.append("\n- Declared route: <<T>>").append(item.route().file())
                .append(':').append(item.route().line())
                .append("<<T>> condition <<T>>").append(item.route().condition())
                .append("<<T>>\n- Guard: <<T>>").append(item.guard().file())
                .append(':').append(item.guard().line())
                .append("<<T>> condition <<T>>").append(item.guard().condition())
                .append("<<T>>; then branch ends in ")
                .append(item.guard().thenBranchEffect());
            if (!item.guard().expression().isEmpty())
                out.append(" <<T>>").append(item.guard().expression()).append("<<T>>");
            out.append("\n- Example data-flow anchors:\n");
            for (ConnectedPath path : item.inputPaths()) {
                if (path.hops().isEmpty()) continue;
                FlowFact first = path.hops().get(0);
                FlowFact last = path.hops().get(path.hops().size() - 1);
                out.append("  - <<T>>").append(path.inputName()).append("<<T>> (")
                    .append(path.weakestStatus()).append(", ")
                    .append(path.hops().size()).append(" hops): <<T>>")
                    .append(first.sourceFile()).append(':').append(first.line())
                    .append("<<T>> → <<T>>")
                    .append(last.sourceFile()).append(':').append(last.line()).append("<<T>>\n");
            }
            out.append("- **BA/engineering question:** For this selected declared route, ")
                .append("where are these values populated, are they valid under the guard, ")
                .append("and what does the conditional return/throw mean for this feature?\n\n");
        }

        if (review.suppressedCount() != 0) {
            out.append("## Excluded from this declared route\n\n");
            for (Finding item : review.findings()) {
                if (item.status() != Status.NOT_SELECTED_IN_DECLARED_BRANCH) continue;
                out.append("- Inputs ");
                appendInputs(out, item);
                out.append(" are **not prioritized for this guarded branch** because ")
                    .append("the supplied feature selectors do not match <<T>>")
                    .append(item.route().file()).append(':').append(item.route().line())
                    .append("<<T>>. This does not exclude other routes.\n");
            }
            out.append('\n');
        }
        if (review.unverifiedCount() != 0) {
            out.append("## Not prioritized — route context unavailable\n\n");
            for (Finding item : review.findings()) {
                if (item.status() != Status.ROUTE_CONTEXT_UNVERIFIED) continue;
                out.append("- Inputs ");
                appendInputs(out, item);
                out.append(": missing sufficient feature selector evidence for <<T>>")
                    .append(item.route().file()).append(':').append(item.route().line())
                    .append("<<T>>.\n");
            }
            out.append('\n');
        }
        out.append("## Scope and remaining unknowns\n\n")
            .append("- A match establishes only a **local source-code route predicate** for ")
            .append("the supplied selectors. It does not prove runtime dispatch, metadata, ")
            .append("flags, deployment configuration, or the absence of other routes.\n")
            .append("- Syntactic returns and throws are not automatically user-visible failures.")
            .append(" Missing input provenance or configuration values remain UNKNOWN.\n")
            .append("- Original source evidence stays in the detailed sections below; ")
            .append("suppressed candidates are not deleted from the audit trail.\n")
            .append("- If no matching guarded flow is found, do not conclude the feature ")
            .append("is safe or has no hidden prerequisites.\n");
        return out.toString().replace("<<T>>", "\u0060");
    }

    private static void appendInputs(StringBuilder out, Finding item) {
        out.append(item.inputNames().stream().map(s -> "\u0060" + s + "\u0060")
            .collect(java.util.stream.Collectors.joining(", ")));
    }
}
