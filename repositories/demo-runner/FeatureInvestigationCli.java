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

    /** Baseline that selects evidence by ID, not any feature-specific field names. */
    public static final class BaselinePlanner implements Planner {
        private static final List<Action> STEPS = List.of(
            Action.EXPLORE_DEPENDENCIES, Action.CHECK_APPLICABILITY,
            Action.INVESTIGATE_INPUT, Action.INSPECT_CONFIGURATION,
            Action.SEEK_COUNTEREVIDENCE);
        @Override public Decision choose(Snapshot state) {
            if (state.history().isEmpty()) return new Decision(Action.DISCOVER_ENTRIES, "", "Discover candidates");
            Set<String> completed = new HashSet<>();
            state.history().forEach(h -> completed.add(h.action() + "|" + h.evidenceId()));
            for (var entry : state.evidence().entrySet()) {
                if (!entry.getValue().candidate()) continue;
                for (Action next : STEPS)
                    if (!completed.contains(next + "|" + entry.getKey()))
                        return new Decision(next, entry.getKey(), "Investigate exact candidate evidence");
            }
            return new Decision(Action.FINISH, "", "No further baseline checks within selected evidence");
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of("repositories");
        String market = null, paymentType = null;
        boolean ai = false;
        int index = 0;
        while (index < args.length) {
            if ("--ai".equals(args[index])) { ai = true; index++; continue; }
            if (index+1 >= args.length) break;
            if ("--root".equals(args[index])) { root = Path.of(args[index+1]); index+=2; }
            else if ("--market".equals(args[index])) { market = args[index+1]; index+=2; }
            else if ("--payment-type".equals(args[index])) { paymentType = args[index+1]; index+=2; }
            else break;
        }
        String requirement = String.join(" ", Arrays.copyOfRange(args,index,args.length)).trim();
        if (requirement.isBlank()) {
            System.err.println("Usage: FeatureInvestigationCli [--root path] [--market VN] [--payment-type IBFT] [--ai] requirement");
            System.exit(2); return;
        }
        var feature = new FeatureRouteApplicability.FeatureContext(market,paymentType);
        String revision = readRevision(root);
        FeatureInvestigationTools tools = new FeatureInvestigationTools(root, revision, feature);
        Planner planner = new BaselinePlanner();
        if (ai) {
            String key = System.getenv("OPENAI_API_KEY");
            if (key == null || key.isBlank()) throw new IllegalArgumentException("OPENAI_API_KEY required for --ai");
            String model = System.getenv("OPENAI_MODEL");
            if (model == null || model.isBlank())
                throw new IllegalArgumentException("OPENAI_MODEL required for --ai");
            var client = new LlmEvidenceAssistant.OpenAiResponsesClient(key, model);
            planner = new ModelInvestigationPlanner(client::complete);
        }
        Run run = FeatureInvestigationAgent.run(requirement, planner, tools, Limits.defaults());
        System.out.println("# Feature Investigation — evidence-first\n\n"
            + "Mode: " + (ai ? "LLM planner" : "deterministic baseline")
            + " | source revision: " + (revision.isBlank() ? "(unverified)" : revision)
            + " | stop: " + run.stop() + "\n");
        for (ActionRecord step : run.state().history())
            System.out.println("- Action: " + step.action() + " " + step.evidenceId()
                + " => " + step.outcome() + " (" + step.added() + " new evidence)");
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
