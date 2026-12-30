package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.Nullable;

final class LoadPacer {
    private static final long GIVE_UP_LAG_NANOS = 1_000_000_000L;
    private static final long MIN_PARK_NANOS = 200_000;
    private static final long WAKE_MARGIN_NS = 100_000;

    private final RunConfig config;
    private final ExecutorService executor;
    private final ScheduledExecutorService retry;
    private final Request echo;
    private final PrintStream control;
    private final LoadMarks marks;
    private final LoadLatencyMetrics latency = new LoadLatencyMetrics();
    private final LoadTimeline timeline;
    private final LoadMetrics metrics;
    private final AtomicBoolean measuring = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final long sendDelay;
    private long sequence;

    LoadPacer(
            final RunConfig config,
            final ExecutorService executor,
            final ScheduledExecutorService retry,
            final byte[] body,
            final PrintStream control) {
        this.config = config;
        this.executor = executor;
        this.retry = retry;
        this.echo = Request.of(LoadSupport.ECHO_TYPE, body);
        this.control = control;
        this.sendDelay = config.sendDelayNanos;
        this.marks = new LoadMarks(config, control);
        this.timeline = new LoadTimeline(config.timedPhases);
        this.metrics = new LoadMetrics(latency, timeline);
    }

    void run(final List<LoadClientSide.LoadConnection> connections, final @Nullable JsonObject negotiated)
            throws IOException, InterruptedException {
        latency.warm();
        final Measurement measurement = config.openLoop
                ? runOpen(connections)
                : new Measurement(
                        runClosed(connections), MeasurementCompletion.COMPLETED, endedConnections(connections));
        control.println(LoadGenReport.json(config, metrics, latency, measurement, marks, negotiated));
        control.flush();
    }

    private static long endedConnections(final List<LoadClientSide.LoadConnection> connections) {
        return connections.stream().filter(LoadClientSide.LoadConnection::ended).count();
    }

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
        marks.enter(LoadPhase.MEASURE);
        measuring.set(true);
        Thread.sleep(config.measure);
        final long measureEnd = System.nanoTime();
        metrics.setWindow(measureStart, measureEnd);
        final long measureNanos = measureEnd - measureStart;
        marks.finish();
        stopped.set(true);
        drain();
        return measureNanos;
    }

    @SuppressWarnings({"PMD.LawOfDemeter"})
    private Measurement runOpen(final List<LoadClientSide.LoadConnection> connections)
            throws IOException, InterruptedException {
        final long measureBegin = System.nanoTime() + config.warmup.toNanos();
        final List<LoadPhase> phases = config.phases;
        long phaseStart = measureBegin;
        metrics.setWindow(measureBegin, measureBegin + config.measured.toNanos());
        timeline.begin(measureBegin);
        warmUp(connections, phases.get(0).ratePerSecond(), measureBegin);
        boolean onSchedule = true;
        for (final LoadPhase next : phases) {
            if (onSchedule) {
                awaitIntended(phaseStart);
                marks.enter(next.name());
                measuring.set(true);
                onSchedule = pace(connections, next.ratePerSecond(), phaseStart, phaseStart + next.nanos());
                phaseStart += next.nanos();
            }
        }
        if (onSchedule) {
            awaitIntended(phaseStart);
        }
        final long measureEnd = onSchedule ? phaseStart : System.nanoTime();
        metrics.setWindow(measureBegin, measureEnd);
        marks.finish();
        stopped.set(true);
        drain();
        return new Measurement(
                Math.max(0, measureEnd - measureBegin),
                onSchedule ? MeasurementCompletion.COMPLETED : MeasurementCompletion.GAVE_UP,
                endedConnections(connections));
    }

    private void warmUp(
            final List<LoadClientSide.LoadConnection> connections, final double ratePerSecond, final long end)
            throws InterruptedException {
        long begin = System.nanoTime();
        while (begin < end && !pace(connections, ratePerSecond, begin, end)) {
            begin = System.nanoTime();
        }
    }

    private boolean pace(
            final List<LoadClientSide.LoadConnection> connections,
            final double ratePerSecond,
            final long begin,
            final long end)
            throws InterruptedException {
        final double intervalNanos = 1e9 / ratePerSecond;
        long intended = begin;
        for (long i = 1; intended < end && System.nanoTime() - intended <= GIVE_UP_LAG_NANOS; i++) {
            awaitIntended(intended + sendDelay);
            send(connections.get((int) (sequence % connections.size())), intended);
            sequence++;
            intended = begin + (long) (i * intervalNanos);
        }
        return intended >= end;
    }

    private static void awaitIntended(final long intended) throws InterruptedException {
        long remaining = intended - System.nanoTime();
        while (remaining > 0 && !Thread.currentThread().isInterrupted()) {
            if (remaining > MIN_PARK_NANOS) {
                LockSupport.parkNanos(remaining - WAKE_MARGIN_NS);
            } else {
                Thread.onSpinWait();
            }
            remaining = intended - System.nanoTime();
        }
        if (Thread.interrupted()) {
            throw new InterruptedException("부하를 보내는 중에 중단됐다");
        }
    }

    private void send(final LoadClientSide.LoadConnection connection, final long intended) {
        if (stopped.get()) {
            return;
        }
        final boolean measured = measuring.get();
        metrics.requestSent(measured, config.openLoop, intended);
        final Result<RequestResult> pending = connection.request(echo).result();
        if (pending.isDone()) {
            complete(connection, measured, intended, pending.resultNow());
        } else {
            final AtomicBoolean completed = new AtomicBoolean();
            final Observation observation = pending.observe(result -> {
                if (completed.compareAndSet(false, true)) {
                    complete(connection, measured, intended, result);
                } else {
                    metrics.resultRepeated();
                }
            });
            ObservationMonitor.watch(
                    observation, retry, completed, () -> complete(connection, measured, intended, null));
        }
    }

    private void complete(
            final LoadClientSide.LoadConnection connection,
            final boolean measured,
            final long intended,
            final @Nullable RequestResult result) {
        if (result == null) {
            metrics.observationFailed(measured);
        } else {
            if (measured) {
                metrics.measurementResponse(result, config.responseBytes, System.nanoTime(), intended);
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

    record Measurement(long measureNanos, MeasurementCompletion completion, long endedConnections) {
        boolean gaveUp() {
            return completion == MeasurementCompletion.GAVE_UP;
        }
    }
}
