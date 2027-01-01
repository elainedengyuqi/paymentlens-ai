package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.Evidence;
import com.paymentlens.demo.FeatureInvestigationAgent.Run;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Conservative source citation LOCATION check, not a semantic-proof checker.
 *
 * A valid anchor means a non-escaping Java file and line exist in the selected
 * source snapshot. It does NOT mean the claim logically follows from that line,
 * that the source matches a deployed revision, or that runtime behavior is known.
 */
public final class SourceCitationAudit {
    private SourceCitationAudit() {}

    public record Count(int addressable, int missing, int invalid) {
        public int total() { return addressable + missing + invalid; }
    }

    public static Count check(Path sourceRoot, Run run) {
        if (run == null) throw new IllegalArgumentException("Run required");
        return check(sourceRoot, run.state().evidence().values());
    }

    public static Count check(Path sourceRoot, Iterable<Evidence> evidence) {
        if (sourceRoot == null || evidence == null)
            throw new IllegalArgumentException("Source root and evidence required");
        Path base;
        try { base = sourceRoot.toRealPath(); }
        catch (IOException failed) { throw new IllegalArgumentException("Source root unavailable", failed); }
        Map<Path, Long> lineCounts = new HashMap<>();
        int addressable = 0, missing = 0, invalid = 0;
        for (Evidence fact : evidence) {
            if (fact == null) { invalid++; continue; }
            if (fact.file() == null || fact.file().isBlank() || fact.line() <= 0) {
                missing++;
                continue;
            }
            try {
                Path path = Path.of(fact.file());
                if (path.isAbsolute() || !path.toString().endsWith(".java")) {
                    invalid++; continue;
                }
                Path candidate = base.resolve(path).normalize();
                if (!candidate.startsWith(base) || !Files.isRegularFile(candidate)
                    || !candidate.toRealPath().startsWith(base)) {
                    invalid++; continue;
                }
                Long count = lineCounts.get(candidate);
                if (count == null) {
                    try (var lines = Files.lines(candidate, StandardCharsets.UTF_8)) {
                        count = lines.count();
                    }
                    lineCounts.put(candidate, count);
                }
                if (fact.line() <= count) addressable++;
                else invalid++;
            } catch (IOException | RuntimeException failed) {
                // Do not leak host paths or file contents into reports.
                invalid++;
            }
        }
        return new Count(addressable, missing, invalid);
    }
}
