package io.github.ppzxc.strand.conformance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class ConformanceReport {

    static final String CORE_PATH = "core";
    static final String NIO_PATH = "nio";
    static final String NETTY_PATH = "netty";
    static final String INTEGRATED_PATH = "integrated";

    private final Map<String, List<VectorOutcome>> byPath;

    private ConformanceReport(final Map<String, List<VectorOutcome>> byPath) {
        final Map<String, List<VectorOutcome>> copy = new LinkedHashMap<>();
        for (final Map.Entry<String, List<VectorOutcome>> entry : byPath.entrySet()) {
            copy.put(entry.getKey(), Collections.unmodifiableList(new ArrayList<>(entry.getValue())));
        }
        this.byPath = Collections.unmodifiableMap(copy);
    }

    static ConformanceReport forPath(final String path, final List<VectorOutcome> outcomes) {
        final Map<String, List<VectorOutcome>> result = new LinkedHashMap<>();
        result.put(path, outcomes);
        return new ConformanceReport(result);
    }

    static ConformanceReport integrated(final Map<String, List<VectorOutcome>> outcomesByPath) {
        final Map<String, Map<String, VectorOutcome>> vectorsByPath = new LinkedHashMap<>();
        final LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (final Map.Entry<String, List<VectorOutcome>> path : outcomesByPath.entrySet()) {
            final Map<String, VectorOutcome> byId = new LinkedHashMap<>();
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

    static VectorOutcome integratedOutcome(final String vectorId, final VectorOutcome core, final VectorOutcome nio) {
        final Map<String, Map<String, VectorOutcome>> byPath = new LinkedHashMap<>();
        byPath.put(CORE_PATH, Collections.singletonMap(vectorId, core));
        byPath.put(NIO_PATH, Collections.singletonMap(vectorId, nio));
        return integrate(vectorId, byPath);
    }

    static VectorOutcome integratedOutcome(
            final String vectorId, final VectorOutcome core, final VectorOutcome nio, final VectorOutcome netty) {
        final Map<String, Map<String, VectorOutcome>> byPath = new LinkedHashMap<>();
        byPath.put(CORE_PATH, Collections.singletonMap(vectorId, core));
        byPath.put(NIO_PATH, Collections.singletonMap(vectorId, nio));
        byPath.put(NETTY_PATH, Collections.singletonMap(vectorId, netty));
        return integrate(vectorId, byPath);
    }

    private static VectorOutcome integrate(
            final String id, final Map<String, Map<String, VectorOutcome>> vectorsByPath) {
        final List<String> failures = new ArrayList<>();
        final List<String> unsupported = new ArrayList<>();
        boolean passed = false;
        for (final Map.Entry<String, Map<String, VectorOutcome>> path : vectorsByPath.entrySet()) {
            final VectorOutcome outcome = path.getValue().get(id);
            if (outcome == null) {
                continue;
            }
            if (outcome.status() == VectorOutcome.Status.FAIL) {
                failures.add(path.getKey() + ": " + String.join(", ", outcome.details()));
            } else if (outcome.status() == VectorOutcome.Status.PASS) {
                passed = true;
            } else {
                for (final String detail : outcome.details()) unsupported.add(path.getKey() + ": " + detail);
            }
        }
        if (!failures.isEmpty()) {
            return VectorOutcome.fail(id, String.join("; ", failures));
        }
        if (passed) {
            return VectorOutcome.pass(id);
        }
        return VectorOutcome.unsupported(id, unsupported);
    }

    int count(final VectorOutcome.Status status) {
        int count = 0;
        for (final List<VectorOutcome> outcomes : byPath.values()) {
            for (final VectorOutcome outcome : outcomes) {
                if (outcome.status() == status) {
                    count++;
                }
            }
        }
        return count;
    }

    List<VectorOutcome> outcomes() {
        final List<VectorOutcome> outcomes = new ArrayList<>();
        for (final List<VectorOutcome> path : byPath.values()) outcomes.addAll(path);
        return Collections.unmodifiableList(outcomes);
    }

    boolean passes() {
        return count(VectorOutcome.Status.FAIL) == 0 && count(VectorOutcome.Status.UNSUPPORTED) == 0;
    }

    String summary() {
        final List<String> details = new ArrayList<>();
        for (final Map.Entry<String, List<VectorOutcome>> path : byPath.entrySet()) {
            for (final VectorOutcome outcome : path.getValue()) {
                if (outcome.status() != VectorOutcome.Status.PASS) {
                    details.add(path.getKey() + "/" + outcome.vectorId() + " " + outcome.status() + " "
                            + outcome.details());
                }
            }
        }
        return "pass=" + count(VectorOutcome.Status.PASS) + ", fail=" + count(VectorOutcome.Status.FAIL)
                + ", unsupported=" + count(VectorOutcome.Status.UNSUPPORTED) + "; " + details;
    }
}
