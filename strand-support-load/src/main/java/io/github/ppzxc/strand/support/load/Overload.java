package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

final class Overload {
    private static final double NORMAL_FRACTION = 0.5;
    private static final String LIMIT = "limit";
    private static final String REQUEST_LIMIT = "requestLimitPerConnection";
    private static final String THROUGHPUT = "throughputPerSecond";

    private final RunConfig config;
    private final double overloadFraction;
    private final PrintStream out;
    private final Judgement judgement = new Judgement();

    Overload(final RunConfig config, final double overloadFraction, final PrintStream out) {
        this.config = config;
        this.overloadFraction = overloadFraction;
        this.out = out;
    }

    Verdict run() throws IOException, InterruptedException, Orchestrator.RunFailed, RunConfig.Invalid {
        final LoadKeys keys = config.tls ? LoadKeys.create(config.certificateName) : null;
        final JsonObject limit = new JsonObject();
        try {
            return measureFrom(keys, limit);
        } catch (Orchestrator.RunFailed failure) {
            final Optional<JsonObject> measured = failure.measured();
            if (!limit.isEmpty() || measured.isPresent()) {
                failure.keep(interrupted(measured.orElseGet(JsonObject::new), limit));
            }
            throw failure;
        }
    }

    private JsonObject interrupted(final JsonObject measured, final JsonObject limit) {
        final JsonObject result;
        if (measured.has(LIMIT)) {
            result = measured;
            limit.asMap().putAll(measured.getAsJsonObject(LIMIT).asMap());
        } else {
            result = report(config, List.of());
            if (!measured.isEmpty()) {
                limit.add("search", measured);
            }
        }
        result.add(LIMIT, limit);
        return result;
    }

    private Verdict measureFrom(final @Nullable LoadKeys keys, final JsonObject limit)
            throws IOException, InterruptedException, Orchestrator.RunFailed, RunConfig.Invalid {
        final JsonObject result;
        if (config.saturation > 0) {
            result = measure(config.saturation, config.requestLimit(), keys);
        } else {
            final LimitSearch.Outcome outcome = new LimitSearch(config, keys, out).search();
            limit.add("search", outcome.json());
            result = switch (outcome) {
                case LimitSearch.Found found -> measure(found.throughput(), 2 * found.inflight(), keys);
                case LimitSearch.NotFound notFound -> unmeasured(notFound.reason());
            };
        }
        final JsonObject measured = result.getAsJsonObject(LIMIT);
        measured.entrySet().forEach(entry -> limit.add(entry.getKey(), entry.getValue()));
        result.add(LIMIT, limit);
        judgement.addTo(result);
        LoadOutput.emit(result, config.output, out);
        if (config.output != null) {
            out.print(VerdictReport.overload(result));
        }
        return judgement.verdict();
    }

    private JsonObject unmeasured(final String reason) {
        judgement.inconclusive(reason);
        final JsonObject result = report(config, List.of());
        result.add(LIMIT, new JsonObject());
        return result;
    }

    private JsonObject measure(final double limit, final int requestLimit, final @Nullable LoadKeys keys)
            throws InterruptedException, Orchestrator.RunFailed, RunConfig.Invalid {
        final Duration length = config.measure;
        final List<LoadPhase> schedule = List.of(
                new LoadPhase("baseline", limit * NORMAL_FRACTION, length),
                new LoadPhase("overload", limit * overloadFraction, length),
                new LoadPhase("recovery", limit * NORMAL_FRACTION, length));
        final RunConfig phased = config.with(
                "--load-model",
                "open",
                "--rate",
                Double.toString(schedule.get(0).ratePerSecond()),
                RunConfig.PHASE_OPTION,
                LoadPhase.format(schedule, 1),
                RunConfig.REQUEST_LIMIT,
                String.valueOf(requestLimit));
        final JsonObject limitJson = new JsonObject();
        limitJson.addProperty(THROUGHPUT, limit);
        limitJson.addProperty(REQUEST_LIMIT, requestLimit);
        final LoadProcessRunner.Result completed;
        try {
            completed = new LoadProcessRunner(phased, keys)
                    .runOnce(phased.ratePerSecond(), RunConfig.LoadModelMode.CONFIGURED);
        } catch (Orchestrator.RunFailed failure) {
            failure.measured().ifPresent(measured -> {
                final JsonObject kept = report(phased, List.of());
                measured.entrySet().forEach(entry -> kept.add(entry.getKey(), entry.getValue()));
                kept.add(LIMIT, limitJson);
                failure.keep(kept);
            });
            throw failure;
        }
        final JsonObject result = report(phased, List.of(completed.output()));
        result.add(LIMIT, limitJson);
        judgement.checkRun(completed.output().getAsJsonObject("measurement"));
        new OverloadReport(schedule, completed, limit).addTo(result, judgement);
        return result;
    }

    private JsonObject report(final RunConfig measured, final List<JsonObject> runs) {
        final JsonObject result = LoadRunReport.buildResult(measured, runs, null, measured.ratePerSecond());
        result.addProperty("kind", "overload");
        result.remove("summary");
        final JsonObject configJson = result.getAsJsonObject("metadata").getAsJsonObject("config");
        for (final String name : List.of("inflight", REQUEST_LIMIT, "rateTargetPerSecond", "repetitions")) {
            configJson.remove(name);
        }
        configJson.addProperty("overloadRateFraction", overloadFraction);
        return result;
    }
}
