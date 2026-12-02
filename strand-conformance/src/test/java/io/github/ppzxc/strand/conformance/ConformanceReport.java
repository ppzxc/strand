package io.github.ppzxc.strand.conformance;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This test-only report aggregates its private path and outcome records; no product boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class ConformanceReport {

    static final String CORE_PATH = "core";
    static final String NIO_PATH = "nio";
    static final String NETTY_PATH = "netty";
    static final String INTEGRATED_PATH = "integrated";

    private final PathOutcomes[] byPath;

    private ConformanceReport(final Map<String, List<VectorOutcome>> byPath) {
        final PathOutcomes[] copy = new PathOutcomes[byPath.size()];
        int index = 0;
        for (final Map.Entry<String, List<VectorOutcome>> entry : byPath.entrySet()) {
            copy[index] = new PathOutcomes(entry.getKey(), entry.getValue().toArray(new VectorOutcome[0]));
            index++;
        }
        this.byPath = copy;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map is local to deterministic report construction.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static ConformanceReport forPath(final String path, final List<VectorOutcome> outcomes) {
        final Map<String, List<VectorOutcome>> result = new LinkedHashMap<>();
        result.put(path, outcomes);
        return new ConformanceReport(result);
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "These ordered maps are local to deterministic report aggregation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static ConformanceReport integrated(final Map<String, List<VectorOutcome>> outcomesByPath) {
        final Map<String, Map<String, VectorOutcome>> vectorsByPath = new LinkedHashMap<>();
        final Set<String> ids = new LinkedHashSet<>();
        for (final Map.Entry<String, List<VectorOutcome>> path : outcomesByPath.entrySet()) {
            final Map<String, VectorOutcome> byId = outcomesById();
            for (final VectorOutcome outcome : path.getValue()) {
                byId.put(outcome.vectorId(), outcome);
                ids.add(outcome.vectorId());
            }
            vectorsByPath.put(path.getKey(), byId);
        }
        final List<VectorOutcome> integrated = new ArrayList<>();
        for (final String id : ids) {
            integrated.add(integrate(id, vectorsByPath));
        }
        return forPath(INTEGRATED_PATH, integrated);
    }

    private static Map<String, VectorOutcome> outcomesById() {
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map is local to deterministic outcome aggregation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static VectorOutcome integratedOutcome(final String vectorId, final VectorOutcome core, final VectorOutcome nio) {
        final Map<String, Map<String, VectorOutcome>> byPath = new LinkedHashMap<>();
        byPath.put(CORE_PATH, Collections.singletonMap(vectorId, core));
        byPath.put(NIO_PATH, Collections.singletonMap(vectorId, nio));
        return integrate(vectorId, byPath);
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map is local to deterministic outcome aggregation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static VectorOutcome integratedOutcome(
            final String vectorId, final VectorOutcome core, final VectorOutcome nio, final VectorOutcome netty) {
        final Map<String, Map<String, VectorOutcome>> byPath = new LinkedHashMap<>();
        byPath.put(CORE_PATH, Collections.singletonMap(vectorId, core));
        byPath.put(NIO_PATH, Collections.singletonMap(vectorId, nio));
        byPath.put(NETTY_PATH, Collections.singletonMap(vectorId, netty));
        return integrate(vectorId, byPath);
    }

    private static VectorOutcome integrate(
            final String vectorId, final Map<String, Map<String, VectorOutcome>> vectorsByPath) {
        final List<String> failures = new ArrayList<>();
        final List<String> unsupported = new ArrayList<>();
        boolean passed = false;
        for (final Map.Entry<String, Map<String, VectorOutcome>> path : vectorsByPath.entrySet()) {
            final VectorOutcome outcome = path.getValue().get(vectorId);
            if (outcome == null) {
                continue;
            }
            switch (outcome.status()) {
                case FAIL:
                    failures.add(path.getKey() + ": " + String.join(", ", outcome.details()));
                    break;
                case PASS:
                    passed = true;
                    break;
                default:
                    for (final String detail : outcome.details()) {
                        unsupported.add(path.getKey() + ": " + detail);
                    }
                    break;
            }
        }
        final VectorOutcome result;
        if (failures.isEmpty()) {
            if (passed) {
                result = VectorOutcome.pass(vectorId);
            } else {
                result = VectorOutcome.unsupported(vectorId, unsupported);
            }
        } else {
            result = VectorOutcome.failed(vectorId, String.join("; ", failures));
        }
        return result;
    }

    int count(final VectorOutcome.Status status) {
        int count = 0;
        for (final PathOutcomes path : byPath) {
            for (final VectorOutcome outcome : path.outcomes) {
                if (outcome.status() == status) {
                    count++;
                }
            }
        }
        return count;
    }

    List<VectorOutcome> outcomes() {
        final List<VectorOutcome> outcomes = new ArrayList<>();
        for (final PathOutcomes path : byPath) {
            for (final VectorOutcome outcome : path.outcomes) {
                outcomes.add(outcome);
            }
        }
        return Collections.unmodifiableList(outcomes);
    }

    boolean passes() {
        return count(VectorOutcome.Status.FAIL) == 0 && count(VectorOutcome.Status.UNSUPPORTED) == 0;
    }

    String summary() {
        final List<String> details = new ArrayList<>();
        for (final PathOutcomes path : byPath) {
            for (final VectorOutcome outcome : path.outcomes) {
                if (outcome.status() != VectorOutcome.Status.PASS) {
                    details.add(
                            path.name + "/" + outcome.vectorId() + " " + outcome.status() + " " + outcome.details());
                }
            }
        }
        return "pass=" + count(VectorOutcome.Status.PASS) + ", fail=" + count(VectorOutcome.Status.FAIL)
                + ", unsupported=" + count(VectorOutcome.Status.UNSUPPORTED) + "; " + details;
    }

    private static final class PathOutcomes {
        final String name;

        final VectorOutcome[] outcomes;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "Private varargs call sites create this array, and the report only iterates it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        PathOutcomes(final String name, final VectorOutcome... outcomes) {
            this.name = name;
            this.outcomes = outcomes;
        }
    }
}
