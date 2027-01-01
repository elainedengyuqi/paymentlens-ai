package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.nio.file.Path;
import java.util.*;
import java.io.IOException;

/**
 * Feature-first investigation; deterministic tool-walk by default, optional LLM planning.
 * Usage: FeatureInvestigationCli [--root repositories] [--market VN] [--payment-type IBFT] [--ai] requirement
 */
public final class FeatureInvestigationCli {
    private FeatureInvestigationCli() {}

    /** Deterministic control: always chooses the first currently permitted evidence-bound step. */
    public static final class BaselinePlanner implements Planner {
        @Override public Decision choose(Snapshot state) {
            var step = InvestigationAgenda.available(state).get(0);
            String reason = "Baseline question: " + step.question();
            if (reason.length() > 400) reason = reason.substring(0, 400);
            return new Decision(step.action(), step.evidenceId(), reason);
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of("repositories");
        Path selectorRolesFile = null;
        String market = null, paymentType = null;
        boolean ai = false, jsonReport = false;
        int index = 0;
        while (index < args.length) {
            if ("--ai".equals(args[index])) { ai = true; index++; continue; }
            if ("--json".equals(args[index])) { jsonReport = true; index++; continue; }
            if (index+1 >= args.length) break;
            if ("--root".equals(args[index])) { root = Path.of(args[index+1]); index+=2; }
            else if ("--route-selectors".equals(args[index])) { selectorRolesFile = Path.of(args[index+1]); index+=2; }
            else if ("--market".equals(args[index])) { market = args[index+1]; index+=2; }
            else if ("--payment-type".equals(args[index])) { paymentType = args[index+1]; index+=2; }
            else break;
        }
        String requirement = String.join(" ", Arrays.copyOfRange(args,index,args.length)).trim();
        if (requirement.isBlank()) {
            System.err.println("Usage: FeatureInvestigationCli [--root path] [--market VN] [--payment-type IBFT] [--route-selectors path.tsv] [--ai] [--json] requirement");
            System.exit(2); return;
        }
        var roles = selectorRolesFile == null
            ? FeatureRouteApplicability.SelectorRoles.empty()
            : FeatureRouteApplicability.readSelectorRoles(selectorRolesFile);
        var feature = new FeatureRouteApplicability.FeatureContext(market,paymentType,roles);
        String revision = readRevision(root);
        FeatureInvestigationTools tools = new FeatureInvestigationTools(root, revision, feature);
        Planner planner = new BaselinePlanner();
        ModelProvider.Selected selected = null;
        if (ai) {
            selected = ModelProvider.fromEnvironment(System.getenv());
            planner = new ModelInvestigationPlanner(selected.client()::complete);
        }
        Run run = FeatureInvestigationAgent.run(requirement, planner, tools, Limits.defaults());
        if (jsonReport) {
            System.out.println(InvestigationReportV2.toJson(run, feature, revision,
                ai ? "LLM planner [" + selected.provider() + " / " + selected.model() + "]"
                    : "deterministic baseline"));
            return;
        }
        System.out.println("# Feature Investigation — evidence-first\n\n"
            + "Mode: " + (ai ? "LLM planner [" + selected.provider() + " / "
                + selected.model() + "]" : "deterministic baseline")
            + " | source revision: " + (revision.isBlank() ? "(unverified)" : revision)
            + " | stop: " + run.stop() + "\n");
        for (ActionRecord step : run.state().history())
            System.out.println("- Action: " + step.action() + " " + step.evidenceId()
                + " => " + step.outcome() + " (" + step.added() + " new evidence)"
                + " | why: " + step.reason());
        if (ai) {
            long correctiveRetries = run.state().history().stream()
                .filter(step -> step.reason().startsWith("MODEL_RETRY_ACCEPTED:")).count();
            long deterministicFallbacks = run.state().history().stream()
                .filter(step -> step.reason().startsWith("PLANNER_FALLBACK:")).count();
            System.out.println("\n## LLM decision reliability");
            System.out.println("- Corrected model selections: " + correctiveRetries);
            System.out.println("- Clearly labeled deterministic planner fallbacks: "
                + deterministicFallbacks);
            System.out.println("- Model failures are not proof of missing code prerequisites.");
        }
        System.out.println("\n## Evidence (source facts are not runtime guarantees)\n");
        run.state().evidence().forEach((id,e)-> System.out.println("- " + id + " ["
            + e.level() + (e.candidate() ? ", POTENTIAL PREREQUISITE" : "")
            + "] " + e.statement() + " | " + e.file() + ":" + e.line()
            + " | exact symbol: " + e.exactSymbol()));
        System.out.println("\n## Open questions");
        run.state().questions().forEach(q->System.out.println("- "+q));
        System.out.println("\n## Unknowns / limits");
        run.state().unknowns().forEach(u->System.out.println("- "+u));
        if (!run.counterchecksOutstanding().isEmpty())
            System.out.println("Counterevidence checks outstanding: " + run.counterchecksOutstanding());
        System.out.println("\n## Readiness decision\nNOT DETERMINED — bounded source investigation, not a runtime or deployment certification.");
        System.out.println("FINISHED means the selected investigation actions completed; it does not mean the feature is ready.");
    }

    private static String readRevision(Path sourceRoot) {
        try {
            String directory = sourceRoot.toAbsolutePath().normalize().toString();
            Process rev = new ProcessBuilder("git", "-C", directory, "rev-parse", "HEAD")
                .redirectErrorStream(true).start();
            String commit = new String(rev.getInputStream().readAllBytes()).trim();
            if (rev.waitFor() != 0 || !commit.matches("[0-9a-fA-F]{40}")) return "";

            // A commit SHA must never be presented as the revision of dirty source files.
            Process status = new ProcessBuilder("git", "-C", directory, "status",
                    "--porcelain", "--untracked-files=all", "--", ".")
                .redirectErrorStream(true).start();
            String changes = new String(status.getInputStream().readAllBytes()).trim();
            if (status.waitFor() != 0 || !changes.isEmpty()) return "";
            return commit;
        } catch (IOException | InterruptedException error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            return "";
        }
    }
}
