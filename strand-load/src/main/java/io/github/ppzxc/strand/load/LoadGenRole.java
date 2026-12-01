package io.github.ppzxc.strand.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.Transport;
import io.github.ppzxc.strand.nio.Credentials;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import org.HdrHistogram.ConcurrentHistogram;
import org.HdrHistogram.Histogram;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class LoadGenRole {
    private static final int WARMUP = 0;
    private static final int MEASURE = 1;
    private static final int DRAIN_PHASE = 2;
    private static final long PARK_LIMIT_NS = 200_000L;
    private static final long PARK_MARGIN_NANOS = 100_000L;

    private final RunConfig config;
    private final ExecutorService executor = LoadSupport.newExecutor("strand-load-client");
    private final ScheduledExecutorService retry = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "strand-load-client-retry");
        thread.setDaemon(true);
        return thread;
    });
    private final byte[] body;

    private final Request echo;

    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong responded = new AtomicLong();

    private final AtomicLong respondedInWindow = new AtomicLong();
    private final AtomicLong windowStart = new AtomicLong();
    private final AtomicLong windowEnd = new AtomicLong(Long.MAX_VALUE);

    private final AtomicLong errors = new AtomicLong();
    private final AtomicLong unknown = new AtomicLong();
    private final AtomicLong observationFails = new AtomicLong();
    private final AtomicLong outstanding = new AtomicLong();
    private final Histogram latency = new ConcurrentHistogram(3_600_000_000L, 3);
    private final Histogram sendLag = new ConcurrentHistogram(3_600_000_000L, 3);

    private static final long BOTTLENECK_US = 5_000;

    private static final long GIVE_UP_LAG_NANOS = 1_000_000_000L;

    private @Nullable PrintStream control;
    private @Nullable JsonObject resourceStart;
    private @Nullable JsonObject resourceEnd;
    private final List<JsonObject> soakSamples = Collections.synchronizedList(new ArrayList<>());
    private final AtomicBoolean sampling = new AtomicBoolean();
    private final AtomicInteger phase = new AtomicInteger(WARMUP);

    private LoadGenRole(final RunConfig config) {
        this.config = config;
        this.body = new byte[config.bodyBytes];
        this.echo = Request.of(LoadSupport.ECHO_TYPE, body);
    }

    static int run(final RunConfig config, final int port, final PrintStream out)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final LoadGenRole role = new LoadGenRole(config);
        role.control = out;
        return role.execute(port, out);
    }

    private int execute(final int port, final PrintStream out)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SSLContext tlsContext =
                config.tls ? LoadTls.clientContext(Paths.get(Objects.requireNonNull(config.keystore))) : null;
        final InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
        final JsonObject negotiated = config.tls ? probeTls(Objects.requireNonNull(tlsContext), address) : null;
        final ClientSide clientSide = Objects.equals(config.loadgenTransport, "netty")
                ? new NettyClientSide(config, executor, tlsContext)
                : new NioClientSide(config, executor, tlsContext);
        final List<LoadConnection> connections = new ArrayList<>();
        for (int i = 0; i < config.connections; i++) {
            final LoadConnection connection = clientSide.connect(address);
            awaitServerReady(connection);
            connections.add(connection);
        }

        ResourceSampler.sample();

        for (long v = 1; v < 3_600_000_000L; v = v * 3 / 2 + 1) {
            latency.recordValue(v);
            sendLag.recordValue(v);
        }
        latency.reset();
        sendLag.reset();
        int exitCode = 0;
        if (config.stall) {
            exitCode = runStalledPeer(connections.get(0), out);
        } else {
            final Measurement measurement = config.openLoop
                    ? runOpen(connections)
                    : new Measurement(runClosed(connections), MeasurementCompletion.COMPLETED);
            final JsonObject resources =
                    ResourceSampler.delta(Objects.requireNonNull(resourceStart), Objects.requireNonNull(resourceEnd));

            final JsonObject result = new JsonObject();
            result.addProperty("requests", sent.get());
            result.addProperty("responses", responded.get());
            result.addProperty("windowResponses", respondedInWindow.get());
            result.addProperty("errors", errors.get());
            result.addProperty("unknown", unknown.get());
            result.addProperty("observationFailures", observationFails.get());
            result.addProperty("measureNanos", measurement.measureNanos());
            result.add("resources", resources);
            if (config.soak) {
                final JsonArray samples = new JsonArray();
                synchronized (soakSamples) {
                    soakSamples.forEach(samples::add);
                }
                result.add("samples", samples);
            }
            if (negotiated != null) {
                result.add("tls", negotiated);
            }
            final JsonObject latencyMicros = new JsonObject();
            latencyMicros.addProperty("p50", latency.getValueAtPercentile(50.0));
            latencyMicros.addProperty("p99", latency.getValueAtPercentile(99.0));
            latencyMicros.addProperty("p999", latency.getValueAtPercentile(99.9));
            latencyMicros.addProperty("max", latency.getMaxValue());
            latencyMicros.addProperty("mean", latency.getMean());
            result.add("latencyMicros", latencyMicros);

            result.addProperty("latencyBasis", config.openLoop ? "scheduled" : "send");
            final long lagP99 = sendLag.getValueAtPercentile(99.0);
            result.addProperty("sendLagP99Micros", lagP99);
            result.addProperty(
                    "loadgenBottleneck", config.openLoop && (measurement.gaveUp() || lagP99 > BOTTLENECK_US));
            out.println(result);
            out.flush();

            for (final LoadConnection connection : connections) {
                connection.close();
            }
            clientSide.shutdown();
            executor.shutdownNow();
        }
        return exitCode;
    }

    @SuppressWarnings({"PMD.LawOfDemeter", "PMD.CloseResource"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The SSLSocket local aliases the Socket held by the same try-with-resources statement.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "TLS probing requires the socket factory exposed by the JDK SSLContext API.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static JsonObject probeTls(final SSLContext context, final InetSocketAddress address) throws IOException {
        try (Socket connected = context.getSocketFactory().createSocket(address.getAddress(), address.getPort())) {
            if (!(connected instanceof SSLSocket socket)) {
                throw new IOException("TLS socket factory returned a non-TLS socket");
            }
            final SSLParameters parameters = socket.getSSLParameters();
            parameters.setApplicationProtocols(new String[] {LoadTls.ALPN});
            socket.setSSLParameters(parameters);
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(LoadSupport.WAIT_SECONDS));
            socket.startHandshake();
            final SSLSession session = socket.getSession();
            final JsonObject tls = new JsonObject();
            tls.addProperty("protocol", session.getProtocol());
            tls.addProperty("cipherSuite", session.getCipherSuite());
            tls.addProperty("alpn", socket.getApplicationProtocol());
            return tls;
        }
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The injected control stream belongs to the caller and must remain open for later phase messages.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void markMeasureStart() throws IOException {
        resourceStart = ResourceSampler.sample();
        if (config.soak) {
            startSoakSampler();
        }
        final PrintStream commandOutput = Objects.requireNonNull(control);
        commandOutput.println("PHASE MEASURE_START");
        commandOutput.flush();
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The injected control stream belongs to the caller and must remain open for later phase messages.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void markMeasureEnd() throws IOException {
        resourceEnd = ResourceSampler.sample();
        sampling.set(false);
        final PrintStream commandOutput = Objects.requireNonNull(control);
        commandOutput.println("PHASE MEASURE_END");
        commandOutput.flush();
    }

    private int runStalledPeer(final LoadConnection connection, final PrintStream out)
            throws ExecutionException, IOException, InterruptedException, TimeoutException {
        connection
                .request(Request.of(LoadSupport.STALL_TYPE, new byte[0]))
                .result()
                .toCompletionStage(executor)
                .toCompletableFuture()
                .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        out.println("PEER_READY");
        out.flush();
        System.in.transferTo(OutputStream.nullOutputStream());

        return 0;
    }

    private void startSoakSampler() {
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

    private long runClosed(final List<LoadConnection> connections) throws IOException, InterruptedException {
        for (final LoadConnection connection : connections) {
            for (int i = 0; i < config.inflight; i++) {
                send(connection, System.nanoTime());
            }
        }
        sleep(config.warmup);
        final long measureStart = System.nanoTime();
        windowStart.set(measureStart);
        markMeasureStart();
        phase.set(MEASURE);
        sleep(config.measure);
        final long measureEnd = System.nanoTime();
        windowEnd.set(measureEnd);
        final long measureNanos = measureEnd - measureStart;
        markMeasureEnd();
        phase.set(DRAIN_PHASE);
        stopped.set(true);
        drain();
        return measureNanos;
    }

    private Measurement runOpen(final List<LoadConnection> connections) throws IOException, InterruptedException {
        final double intervalNanos = 1e9 / config.rate;
        final long start = System.nanoTime();
        final long warmupEnd = start + config.warmupNanos();
        long measureEnd = warmupEnd + config.measureNanos();
        final long measureBegin = warmupEnd;
        boolean gaveUp = false;
        windowStart.set(measureBegin);
        windowEnd.set(measureEnd);
        for (long i = 0; ; i++) {
            final long intended = start + (long) (i * intervalNanos);
            if (intended >= measureEnd) {
                break;
            }
            long now = System.nanoTime();
            if (now - intended > GIVE_UP_LAG_NANOS) {
                gaveUp = true;
                measureEnd = now;
                windowEnd.set(measureEnd);
                break;
            }
            for (now = System.nanoTime(); now < intended; now = System.nanoTime()) {
                final long remaining = intended - now;
                if (remaining > PARK_LIMIT_NS) {
                    LockSupport.parkNanos(remaining - PARK_MARGIN_NANOS);
                } else {
                    Thread.onSpinWait();
                }
            }
            final int next = intended < warmupEnd ? WARMUP : MEASURE;
            if (next == MEASURE && phase.get() != MEASURE) {
                markMeasureStart();
            }
            phase.set(next);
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

    private enum MeasurementCompletion {
        COMPLETED,
        GAVE_UP
    }

    private record Measurement(long measureNanos, MeasurementCompletion completion) {
        boolean gaveUp() {
            return completion == MeasurementCompletion.GAVE_UP;
        }
    }

    private void awaitServerReady(final LoadConnection connection)
            throws ExecutionException, InterruptedException, TimeoutException {
        final long limit =
                System.nanoTime() + Duration.ofSeconds(LoadSupport.WAIT_SECONDS).toNanos();
        long pauseMillis = 5;
        while (true) {
            final RequestResult result = connection
                    .request(
                            Request.of(LoadSupport.ECHO_TYPE, body),
                            RequestOptions.deadlineAfter(LoadSupport.PREPARE_DEADLINE))
                    .result()
                    .toCompletionStage(executor)
                    .toCompletableFuture()
                    .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            final boolean refused =
                    result.status() == Status.UNAVAILABLE && result.certainty() == Certainty.NOT_PROCESSED;
            if (!refused) {
                return;
            }
            if (System.nanoTime() >= limit) {
                throw new IllegalStateException("서버가 준비되지 않았다");
            }
            Thread.sleep(Duration.ofMillis(pauseMillis));
            pauseMillis = Math.min(pauseMillis * 2, 100);
        }
    }

    private void send(final LoadConnection connection, final long intended) {
        if (stopped.get()) {
            return;
        }
        final int tag = phase.get();
        outstanding.incrementAndGet();
        if (tag == MEASURE) {
            sent.incrementAndGet();
            if (config.openLoop) {
                sendLag.recordValue(Math.max(0, (System.nanoTime() - intended) / 1_000));
            }
        }
        final AtomicBoolean completed = new AtomicBoolean();
        final Observation observation = connection.request(echo).result().observe(result -> {
            if (!completed.compareAndSet(false, true)) {
                return;
            }
            final long done = System.nanoTime();
            if (tag == MEASURE && classify(result)) {
                if (inMeasurementWindow(done, windowStart.get(), windowEnd.get())) {
                    respondedInWindow.incrementAndGet();
                }
                latency.recordValue(Math.max(0, (done - intended) / 1_000));
            }
            final boolean failed = result.certainty() != Certainty.RESPONSE || result.status() != Status.OK;
            outstanding.decrementAndGet();
            if (!config.openLoop && !stopped.get()) {

                if (failed) {
                    CompletableFuture.delayedExecutor(10, TimeUnit.MILLISECONDS, retry)
                            .execute(() -> executor.execute(() -> send(connection, System.nanoTime())));
                } else {
                    executor.execute(() -> send(connection, System.nanoTime()));
                }
            }
        });
        ObservationMonitor.watch(observation, retry, completed, () -> {
            observationFails.incrementAndGet();
            outstanding.decrementAndGet();
            if (!config.openLoop && !stopped.get()) {
                CompletableFuture.delayedExecutor(10, TimeUnit.MILLISECONDS, retry)
                        .execute(() -> executor.execute(() -> send(connection, System.nanoTime())));
            }
        });
    }

    static boolean inMeasurementWindow(final long completedAt, final long start, final long end) {
        return completedAt >= start && completedAt < end;
    }

    private boolean classify(final RequestResult result) {
        final boolean success = result.certainty() == Certainty.RESPONSE
                && result.status() == Status.OK
                && result.payload().length == body.length;
        if (result.certainty() == Certainty.UNKNOWN) {
            unknown.incrementAndGet();
        } else if (success) {
            responded.incrementAndGet();
        } else {
            errors.incrementAndGet();
        }
        return success;
    }

    private void drain() throws InterruptedException {
        final long limit =
                System.nanoTime() + Duration.ofSeconds(LoadSupport.WAIT_SECONDS).toNanos();
        while (outstanding.get() > 0 && System.nanoTime() < limit) {
            Thread.sleep(Duration.ofMillis(5));
        }
    }

    private static void sleep(final Duration duration) throws InterruptedException {
        if (!duration.isZero()) {
            Thread.sleep(duration);
        }
    }

    interface LoadConnection {
        RequestHandle request(Request request);

        RequestHandle request(Request request, RequestOptions options);

        void close();
    }

    interface ClientSide {
        LoadConnection connect(InetSocketAddress address)
                throws ExecutionException, InterruptedException, TimeoutException;

        void shutdown() throws ExecutionException, InterruptedException, TimeoutException;
    }

    private static ResourceLimits clientLimits(final RunConfig config, final MinimumProgressSpace space) {
        return LoadSupport.limits(space, config.connections, config.requestLimit(), config.bodyBytes);
    }

    private static final class NioClientSide implements ClientSide {
        private final NioStrandClient client;

        NioClientSide(final RunConfig config, final ExecutorService executor, final @Nullable SSLContext tlsContext) {
            final NioSecurity security =
                    config.tls ? NioSecurity.tls(Objects.requireNonNull(tlsContext)) : NioSecurity.externallySecured();
            final MinimumProgressSpace space = NioMinimumProgress.of(
                    security, LoadSupport.maxFrameSize(config.bodyBytes), config.requestLimit(), config.requestLimit());
            this.client = NioStrandClient.builder()
                    .executor(executor)
                    .resourceLimits(clientLimits(config, space))
                    .preparationDeadline(LoadSupport.PREPARE_DEADLINE)
                    .shutdownGrace(LoadSupport.SHUTDOWN_GRACE)
                    .shutdownDeadline(LoadSupport.SHUTDOWN_DEADLINE)
                    .writeQueueBytes(LoadSupport.WRITE_QUEUE_BYTES)
                    .closeFinishDeadline(LoadSupport.FINISH_DEADLINE)
                    .maxFrameSize(LoadSupport.maxFrameSize(config.bodyBytes))
                    .security(security)
                    .credentials(Credentials.of(LoadSupport.AUTH_MECHANISM, LoadSupport.AUTH_SECRET))
                    .handler(request -> request.respond(Status.OK, new byte[0]))
                    .build();
        }

        @Override
        public LoadConnection connect(final InetSocketAddress address)
                throws ExecutionException, InterruptedException, TimeoutException {
            final NioStrandConnection connection = client.connectAttempt(address)
                    .result()
                    .toCompletableFuture()
                    .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            return new LoadConnection() {
                @Override
                public RequestHandle request(final Request request) {
                    return connection.request(request);
                }

                @Override
                public RequestHandle request(final Request request, final RequestOptions options) {
                    return connection.request(request, options);
                }

                @Override
                public void close() {
                    connection.close();
                }
            };
        }

        @Override
        public void shutdown() throws ExecutionException, InterruptedException, TimeoutException {
            client.shutdown().toCompletableFuture().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    private static final class NettyClientSide implements ClientSide {
        private static final int EVENT_LOOPS = 2;
        private final EventLoopGroup eventLoops = new NioEventLoopGroup(EVENT_LOOPS);
        private final NettyStrandClient client;
        private final Transport transport;

        NettyClientSide(final RunConfig config, final ExecutorService executor, final @Nullable SSLContext tlsContext) {
            final NettySecurity security = config.tls
                    ? NettySecurity.tls(Objects.requireNonNull(tlsContext))
                    : NettySecurity.externallySecured();
            final MinimumProgressSpace space = NettyMinimumProgress.of(
                    security, LoadSupport.maxFrameSize(config.bodyBytes), config.requestLimit(), config.requestLimit());
            this.transport = Objects.equals(config.binding, "websocket")
                    ? Transport.webSocket(LoadSupport.WS_PATH)
                    : Transport.tcp();
            this.client = NettyStrandClient.builder()
                    .eventLoopGroup(eventLoops)
                    .executor(executor)
                    .resourceLimits(clientLimits(config, space))
                    .preparationDeadline(LoadSupport.PREPARE_DEADLINE)
                    .shutdownGrace(LoadSupport.SHUTDOWN_GRACE)
                    .shutdownDeadline(LoadSupport.SHUTDOWN_DEADLINE)
                    .writeQueueBytes(LoadSupport.WRITE_QUEUE_BYTES)
                    .closeFinishDeadline(LoadSupport.FINISH_DEADLINE)
                    .maxFrameSize(LoadSupport.maxFrameSize(config.bodyBytes))
                    .security(security)
                    .credentials(io.github.ppzxc.strand.netty.Credentials.of(
                            LoadSupport.AUTH_MECHANISM, LoadSupport.AUTH_SECRET))
                    .handler(request -> request.respond(Status.OK, new byte[0]))
                    .build();
        }

        @Override
        public LoadConnection connect(final InetSocketAddress address)
                throws ExecutionException, InterruptedException, TimeoutException {
            final NettyStrandConnection connection =
                    client.connectAttempt(address, transport).result().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            return new LoadConnection() {
                @Override
                public RequestHandle request(final Request request) {
                    return connection.request(request);
                }

                @Override
                public RequestHandle request(final Request request, final RequestOptions options) {
                    return connection.request(request, options);
                }

                @Override
                public void close() {
                    connection.close();
                }
            };
        }

        @Override
        public void shutdown() throws ExecutionException, InterruptedException, TimeoutException {
            client.shutdown().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            eventLoops.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }
}
