package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "This standalone load generator owns a sampler thread and pacing waits; the J2EE web-application restriction does not apply.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class LoadPacer {
    private static final int WARMUP = 0;
    private static final int MEASURE = 1;
    private static final int DRAIN_PHASE = 2;
    private static final long GIVE_UP_LAG_NANOS = 1_000_000_000L;
    private static final long MIN_PARK_NANOS = 200_000;
    private static final long WAKE_MARGIN_NS = 100_000;

    private final RunConfig config;
    private final ExecutorService executor;
    private final ScheduledExecutorService retry;
    private final byte[] body;
    private final Request echo;
    private final PrintStream control;
    private final LoadLatencyMetrics latency = new LoadLatencyMetrics();
    private final LoadMetrics metrics = new LoadMetrics(latency);
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final Queue<JsonObject> soakSamples = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean sampling = new AtomicBoolean();
    private final AtomicInteger phase = new AtomicInteger(WARMUP);
    private @Nullable JsonObject resourceStart;
    private @Nullable JsonObject resourceEnd;

    LoadPacer(
            final RunConfig config,
            final ExecutorService executor,
            final ScheduledExecutorService retry,
            final byte[] body,
            final PrintStream control) {
        this.config = config;
        this.executor = executor;
        this.retry = retry;
        this.body = body.clone();
        this.echo = Request.of(LoadSupport.ECHO_TYPE, this.body);
        this.control = control;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Measurement result and resource delta are initialized after the scheduler completes.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void run(final List<LoadClientSide.LoadConnection> connections, final @Nullable JsonObject negotiated)
            throws IOException, InterruptedException {
        latency.warm();
        final Measurement measurement = config.openLoop
                ? runOpen(connections)
                : new Measurement(runClosed(connections), MeasurementCompletion.COMPLETED);
        final JsonObject resources =
                ResourceSampler.delta(Objects.requireNonNull(resourceStart), Objects.requireNonNull(resourceEnd));
        LoadGenReport.write(config, metrics, latency, measurement, resources, negotiated, soakSamples, control);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The soak sampler thread is created when the measurement window opens.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void markMeasureStart() throws IOException {
        resourceStart = ResourceSampler.sample();
        if (config.soak) {
            sampling.set(true);
            final Thread thread = new Thread(() -> {
                while (sampling.get()) {
                    try {
                        soakSamples.add(ResourceSampler.sample());
                        Thread.sleep(config.sampleInterval);
                    } catch (IOException | InterruptedException e) {
                        return;
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }
        control.println("PHASE MEASURE_START");
        control.flush();
    }

    private void markMeasureEnd() throws IOException {
        resourceEnd = ResourceSampler.sample();
        sampling.set(false);
        control.println("PHASE MEASURE_END");
        control.flush();
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The measured interval starts after warmup and ends after the configured wait.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private long runClosed(final List<LoadClientSide.LoadConnection> connections)
            throws IOException, InterruptedException {
        for (final LoadClientSide.LoadConnection connection : connections) {
            for (int i = 0; i < config.inflight; i++) {
                send(connection, System.nanoTime());
            }
        }
        Thread.sleep(config.warmup);
        final long measureStart = System.nanoTime();
        metrics.setWindow(measureStart, Long.MAX_VALUE);
        markMeasureStart();
        phase.set(MEASURE);
        Thread.sleep(config.measure);
        final long measureEnd = System.nanoTime();
        metrics.setWindow(measureStart, measureEnd);
        final long measureNanos = measureEnd - measureStart;
        markMeasureEnd();
        phase.set(DRAIN_PHASE);
        stopped.set(true);
        drain();
        return measureNanos;
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Open-loop timestamps and lag checks advance inside the scheduling loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "RunConfig is an immutable data carrier; the scheduler reads its durations to define one run window.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private Measurement runOpen(final List<LoadClientSide.LoadConnection> connections)
            throws IOException, InterruptedException {
        final double intervalNanos = 1e9 / config.ratePerSecond();
        final long start = System.nanoTime();
        final long warmupEnd = start + config.warmup.toNanos();
        long measureEnd = warmupEnd + config.measure.toNanos();
        final long measureBegin = warmupEnd;
        boolean gaveUp = false;
        metrics.setWindow(measureBegin, measureEnd);
        for (long i = 0; ; i++) {
            final long intended = start + (long) (i * intervalNanos);
            if (intended >= measureEnd) {
                break;
            }
            final long now = System.nanoTime();
            if (now - intended > GIVE_UP_LAG_NANOS) {
                gaveUp = true;
                measureEnd = now;
                metrics.setWindow(measureBegin, measureEnd);
                break;
            }
            awaitIntended(intended);
            advancePhase(intended, warmupEnd);
            send(connections.get((int) (i % connections.size())), intended);
        }
        if (resourceStart == null) {
            markMeasureStart();
        }
        markMeasureEnd();
        phase.set(DRAIN_PHASE);
        stopped.set(true);
        drain();
        return new Measurement(
                Math.max(0, measureEnd - measureBegin),
                gaveUp ? MeasurementCompletion.GAVE_UP : MeasurementCompletion.COMPLETED);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The clock value must be refreshed after each park or spin.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void awaitIntended(final long intended) {
        long now = System.nanoTime();
        while (now < intended) {
            if (intended - now > MIN_PARK_NANOS) {
                LockSupport.parkNanos(intended - now - WAKE_MARGIN_NS);
            } else {
                Thread.onSpinWait();
            }
            now = System.nanoTime();
        }
    }

    private void advancePhase(final long intended, final long warmupEnd) throws IOException {
        if (intended >= warmupEnd && phase.get() != MEASURE) {
            markMeasureStart();
        }
        phase.set(intended < warmupEnd ? WARMUP : MEASURE);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The phase tag and completion guard are captured before the asynchronous callback.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void send(final LoadClientSide.LoadConnection connection, final long intended) {
        if (stopped.get()) {
            return;
        }
        final int tag = phase.get();
        metrics.requestSent(tag == MEASURE, config.openLoop, intended);
        final AtomicBoolean completed = new AtomicBoolean();
        final Observation observation = connection.request(echo).result().observe(result -> {
            if (completed.compareAndSet(false, true)) {
                complete(connection, tag, intended, result);
            }
        });
        ObservationMonitor.watch(observation, retry, completed, () -> complete(connection, tag, intended, null));
    }

    private void complete(
            final LoadClientSide.LoadConnection connection,
            final int tag,
            final long intended,
            final @Nullable RequestResult result) {
        if (result == null) {
            metrics.observationFailed();
        } else {
            if (tag == MEASURE) {
                metrics.measurementResponse(result, body.length, System.nanoTime(), intended);
            }
            metrics.responseFinished();
        }
        if (!config.openLoop && !stopped.get()) {
            if (result == null || metrics.failedResponse(result)) {
                CompletableFuture.delayedExecutor(10, TimeUnit.MILLISECONDS, retry)
                        .execute(() -> executor.execute(() -> send(connection, System.nanoTime())));
            } else {
                executor.execute(() -> send(connection, System.nanoTime()));
            }
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The drain deadline starts when the measurement has completed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void drain() throws InterruptedException {
        final long limit =
                System.nanoTime() + Duration.ofSeconds(LoadSupport.WAIT_SECONDS).toNanos();
        while (metrics.outstandingCount() > 0 && System.nanoTime() < limit) {
            Thread.sleep(Duration.ofMillis(5));
        }
    }

    enum MeasurementCompletion {
        COMPLETED,
        GAVE_UP
    }

    record Measurement(long measureNanos, MeasurementCompletion completion) {
        boolean gaveUp() {
            return completion == MeasurementCompletion.GAVE_UP;
        }
    }
}
