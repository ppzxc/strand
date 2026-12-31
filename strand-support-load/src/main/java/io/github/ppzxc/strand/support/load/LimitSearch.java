package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import org.jspecify.annotations.Nullable;

final class LimitSearch {
    private static final int FIRST_INFLIGHT = 8;
    private static final int LAST_INFLIGHT = 1024;
    private static final int FLAT_STEPS = 2;
    private static final double RISE = 1.05;
    private static final long CONNECTION_BYTES = 32L << 20;
    private static final long TOTAL_BYTES = 1L << 30;
    private static final String CONFIRMATION = "confirmation";
    private static final String INFLIGHT = "inflight";
    private static final String THROUGHPUT = "throughputPerSecond";
    private static final String LOADGEN_BOUND = "loadgenCpuSaturated";
    private static final String NO_SUCCESS = "성공한 요청이 없다";
    private static final String CPU_REASON =
            "부하 생성기의 CPU 사용량이 쓸 수 있는 코어 수의 80% 이상이라 서버 한계인지 알 수 없다. 부하 생성기를 늘려 다시 잰다. 연결당 동시 요청 수: ";

    private final RunConfig config;
    private final @Nullable LoadKeys keys;
    private final PrintStream out;
    private final JsonArray steps = new JsonArray();
    private final JsonObject conditions = new JsonObject();
    private int bestInflight;
    private double bestThroughput;
    private int flatSteps;

    sealed interface Outcome {
        JsonObject json();
    }

    record Found(JsonObject json, JsonObject confirmation, int inflight, double throughput) implements Outcome {}

    record NotFound(JsonObject json, String reason) implements Outcome {}

    LimitSearch(final RunConfig config, final @Nullable LoadKeys keys, final PrintStream out) {
        this.config = config;
        this.keys = keys;
        this.out = out;
    }

    Outcome search() throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        try {
            return searchLimit();
        } catch (Orchestrator.RunFailed failure) {
            if (!steps.isEmpty()) {
                final JsonObject measured = notFound(failure.getMessage()).json();
                failure.measured()
                        .ifPresent(confirmation -> measured.add("confirmationRuns", confirmation.get("runs")));
                failure.keep(measured);
            }
            throw failure;
        }
    }

    private Outcome searchLimit() throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        int inflight = FIRST_INFLIGHT;
        String reason = capReason(inflight);
        while (reason.isEmpty() && flatSteps < FLAT_STEPS) {
            reason = step(inflight);
            inflight *= 2;
            if (reason.isEmpty() && flatSteps < FLAT_STEPS) {
                reason = capReason(inflight);
            }
        }
        if (reason.isEmpty() && bestThroughput <= 0) {
            reason = NO_SUCCESS;
        }
        return reason.isEmpty() ? confirm() : notFound(reason);
    }

    private String capReason(final int inflight) {
        final long connectionBytes = (long) inflight * (config.requestBytes + config.responseBytes);
        final String cap;
        if (inflight > LAST_INFLIGHT) {
            cap = "연결당 동시 요청 수 상한 " + LAST_INFLIGHT;
        } else if (connectionBytes > CONNECTION_BYTES) {
            cap = "진행 중인 본문의 연결당 상한 32MiB";
        } else if (connectionBytes * config.connections > TOTAL_BYTES) {
            cap = "진행 중인 본문의 전체 상한 1GiB";
        } else {
            cap = "";
        }
        return cap.isEmpty() ? "" : cap + "에 닿을 때까지 처리량이 더 오르지 않는 지점을 찾지 못했다";
    }

    private String step(final int inflight)
            throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final JsonObject run = new LoadProcessRunner(config.searchStep(inflight), keys)
                .runOnce(0, RunConfig.LoadModelMode.CLOSED_OVERRIDE)
                .output();
        for (final String name : new String[] {"machines", MarkdownRow.SHARED_HOST}) {
            conditions.add(name, run.get(name));
        }
        final JsonObject measurement = run.getAsJsonObject("measurement");
        final double throughput = measurement.get(THROUGHPUT).getAsDouble();
        flatSteps = throughput > 0 && throughput >= bestThroughput * RISE ? 0 : flatSteps + 1;
        if (throughput > bestThroughput) {
            bestThroughput = throughput;
            bestInflight = inflight;
        }
        final JsonObject step = new JsonObject();
        step.addProperty(INFLIGHT, inflight);
        for (final String name : new String[] {THROUGHPUT, "errors", "unknown", LOADGEN_BOUND}) {
            step.add(name, measurement.get(name));
        }
        step.add("resources", measurement.get("resources"));
        steps.add(step);
        return measurement.get(LOADGEN_BOUND).getAsBoolean() ? CPU_REASON + inflight : "";
    }

    private Outcome confirm() throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final JsonObject confirmation =
                new Orchestrator(config.with("--inflight", String.valueOf(bestInflight)), out, keys).execute();
        final boolean loadgenBound = confirmation.getAsJsonArray("runs").asList().stream()
                .anyMatch(run -> run.getAsJsonObject()
                        .getAsJsonObject("measurement")
                        .get(LOADGEN_BOUND)
                        .getAsBoolean());
        final JsonObject confirmed = confirmation.getAsJsonObject("summary").getAsJsonObject(THROUGHPUT);
        final double throughput = confirmed.get("median").getAsDouble();
        final Outcome outcome;
        if (loadgenBound || throughput <= 0) {
            final NotFound notFound = notFound(loadgenBound ? CPU_REASON + bestInflight : NO_SUCCESS);
            notFound.json().add(CONFIRMATION, confirmed);
            outcome = notFound;
        } else {
            final JsonObject json = json(true);
            json.addProperty(INFLIGHT, bestInflight);
            json.addProperty(THROUGHPUT, throughput);
            json.add(CONFIRMATION, confirmed);
            outcome = new Found(json, confirmation, bestInflight, throughput);
        }
        return outcome;
    }

    private NotFound notFound(final String reason) {
        final JsonObject json = json(false);
        json.addProperty("reason", reason);
        return new NotFound(json, reason);
    }

    private JsonObject json(final boolean found) {
        final JsonObject json = conditions.deepCopy();
        json.addProperty("found", found);
        json.add("steps", steps);
        return json;
    }
}
