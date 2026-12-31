package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

final class Judgement {
    static final String OUTCOME = "verdict";
    static final String VIOLATIONS = "violations";
    static final String REASONS = "inconclusiveReasons";

    private final JsonArray violations;
    private final JsonArray reasons;

    Judgement() {
        this.violations = new JsonArray();
        this.reasons = new JsonArray();
    }

    void violated(final String invariant, final String detail) {
        final JsonObject violation = new JsonObject();
        violation.addProperty("invariant", invariant);
        violation.addProperty("detail", detail);
        violations.add(violation);
    }

    void requireZero(final long count, final String invariant, final String what) {
        if (count > 0) {
            violated(invariant, what + " " + count + "건");
        }
    }

    void inconclusive(final String reason) {
        reasons.add(reason);
    }

    void checkRun(final JsonObject measurement) {
        if (measurement.get("loadgenBottleneck").getAsBoolean()) {
            inconclusive("부하 생성기가 도착률 일정을 지키지 못했다");
        }
        if (measurement.get("loadgenCpuSaturated").getAsBoolean()) {
            inconclusive("부하 생성기의 CPU 사용량이 쓸 수 있는 코어 수의 80% 이상이다");
        }
        final long ended = count(measurement, ConnectionEnds.COUNT);
        requireZero(ended, "connectionsKept", "시험 중 끝난 연결");
        if (ended == 0) {
            requireZero(count(measurement, "unknown"), "noUnknown", "연결이 유지되는 동안 결과 모름");
        }
        requireZero(count(measurement, "observationFailures"), "noObservationFailure", "결과 관찰 실패");
        final long outstanding = count(measurement, "outstanding");
        final long repeated = count(measurement, "repeatedResults");
        final long missing = count(measurement, "requests")
                - count(measurement, "responses")
                - count(measurement, "errors")
                - count(measurement, "unknown")
                - count(measurement, "observationFailures");
        if (outstanding + repeated + Math.abs(missing) > 0) {
            violated(
                    "oneResultPerRequest",
                    "마무리 대기 뒤 남은 요청 " + outstanding + "건, 결과를 두 번 이상 낸 요청 " + repeated + "건, 요청 수와 결과 수의 차이 " + missing
                            + "건");
        }
    }

    Verdict verdict() {
        final Verdict verdict;
        if (reasons.isEmpty()) {
            verdict = violations.isEmpty() ? Verdict.PASS : Verdict.VIOLATED;
        } else {
            verdict = Verdict.INCONCLUSIVE;
        }
        return verdict;
    }

    void addTo(final JsonObject result) {
        result.addProperty(OUTCOME, verdict().name());
        result.add(VIOLATIONS, violations);
        result.add(REASONS, reasons);
    }

    private static long count(final JsonObject measurement, final String name) {
        return measurement.get(name).getAsLong();
    }
}
