package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import io.github.ppzxc.strand.nio.internal.NioTestSupport;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.IntUnaryOperator;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class WirePeer implements AutoCloseable {

    static final ExecutorService HANDLERS = NioTestSupport.newExecutor("integration-handler");

    private static final long POLL_NANOS = TimeUnit.MICROSECONDS.toNanos(200);

    static final String REQUEST_RECEIVED = "REQUEST_RECEIVED";
    static final String RESULT = "RESULT";
    static final String CLOSED = "CLOSED";

    private final TransportWire.Connection connection;
    private final TransportWire.@Nullable Client owner;
    private final @Nullable ControlledPassage controlledPassage;
    private final Inbox inbox;
    private final CompletableFuture<CloseNotice> closed = new CompletableFuture<>();
    private final List<CloseNotice> closeHistory = new CopyOnWriteArrayList<>();
    private final List<CompletableFuture<@Nullable Void>> resultsLogged = new CopyOnWriteArrayList<>();

    static final class Inbox {
        private final BlockingQueue<TransportWire.Incoming> requests = new LinkedBlockingQueue<>();
        private final List<String> log = new CopyOnWriteArrayList<>();

        void record(final String event) {
            log.add(event);
        }

        TransportWire.Incoming awaitRequest(final long timeoutMillis) throws InterruptedException {
            final TransportWire.Incoming request = requests.poll(timeoutMillis, TimeUnit.MILLISECONDS);
            if (request == null) {
                throw new AssertionError("요청을 " + timeoutMillis + "ms 안에 받지 못했다");
            }
            return request;
        }

        List<TransportWire.Incoming> drainRequests() {
            final List<TransportWire.Incoming> drained = new ArrayList<>();
            requests.drainTo(drained);
            return drained;
        }

        List<String> logSnapshot() {
            return new ArrayList<>(log);
        }

        TransportWire.Handler handler(final @Nullable IntUnaryOperator statusForType) {
            return request -> {
                log.add(REQUEST_RECEIVED);
                requests.add(request);
                if (statusForType != null) {
                    request.respond(statusForType.applyAsInt(request.type()), Fixtures.payload("ok"));
                }
            };
        }
    }

    static final class SentRequest {
        private final RequestHandle handle;

        private SentRequest(final RequestHandle handle) {
            this.handle = handle;
        }

        boolean isResultRetained() {
            return handle.result().isDone();
        }

        CompletableFuture<RequestResult> result() {
            return handle.result().toCompletionStage(HANDLERS).toCompletableFuture();
        }

        void cancel() {
            handle.cancel();
        }

        void observe(final Runnable action) {
            handle.result().observe(result -> action.run());
        }
    }

    WirePeer(
            final TransportWire.Connection connection,
            final TransportWire.@Nullable Client owner,
            final @Nullable ControlledPassage passage,
            final Inbox inbox) {
        this.connection = connection;
        this.owner = owner;
        this.controlledPassage = passage;
        this.inbox = inbox;
        connection.closed().observe(notice -> {
            inbox.record(CLOSED);
            closeHistory.add(notice);
            closed.complete(notice);
        });
    }

    static WirePeer connect(final Transport transport, final int port, final @Nullable IntUnaryOperator statusForType) {
        return Fixtures.await(connectLater(transport, port, statusForType));
    }

    static WirePeer connect(
            final Transport transport,
            final int port,
            final @Nullable IntUnaryOperator statusForType,
            final Duration idlePingInterval) {
        return Fixtures.await(connectLater(transport, port, statusForType, idlePingInterval));
    }

    static CompletableFuture<WirePeer> connectLater(
            final Transport transport, final int port, final @Nullable IntUnaryOperator statusForType) {
        return connectLater(transport, port, statusForType, null);
    }

    private static CompletableFuture<WirePeer> connectLater(
            final Transport transport,
            final int port,
            final @Nullable IntUnaryOperator statusForType,
            final @Nullable Duration idlePingInterval) {
        final Inbox inbox = new Inbox();
        final TransportWire wire = transport.wire();
        final TransportWire.Client client = wire.newClient(inbox.handler(statusForType), idlePingInterval);
        return client.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port))
                .thenApplyAsync(
                        connection -> new WirePeer(connection, client, wire.claimPassage(false), inbox), HANDLERS);
    }

    ControlledPassage passage() {
        final ControlledPassage wrapped = controlledPassage;
        if (wrapped == null) {
            throw new IllegalStateException("PassageObservation으로 감싼 통로가 아니다");
        }
        return wrapped;
    }

    SentRequest request(final int type, final byte[] payload) {
        return new SentRequest(connection.request(Request.of(type, payload)));
    }

    void closeConnection() {
        connection.close();
    }

    TransportWire.Incoming awaitRequest() throws InterruptedException {
        return inbox.awaitRequest(Fixtures.TIMEOUT_MS);
    }

    List<TransportWire.Incoming> drainRequests() {
        return inbox.drainRequests();
    }

    OptionalLong authenticated() {
        return connection.credentialLifetime();
    }

    CloseNotice awaitClosed() throws InterruptedException {
        try {
            return closed.get(Fixtures.TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError("연결 종료 알림을 " + Fixtures.TIMEOUT_MS + "ms 안에 받지 못했다", e);
        }
    }

    List<String> log() {
        return inbox.logSnapshot();
    }

    void logResult(final SentRequest sent) {
        final CompletableFuture<@Nullable Void> logged = new CompletableFuture<>();
        sent.observe(() -> {
            inbox.record(RESULT);
            logged.complete(null);
        });
        resultsLogged.add(logged);
    }

    void awaitResultsLogged() {
        for (final CompletableFuture<@Nullable Void> logged : resultsLogged) {
            Fixtures.await(logged);
        }
    }

    List<CloseNotice> closedNotices() {
        return new ArrayList<>(closeHistory);
    }

    void awaitReceivedBytes(final long atLeast) {
        awaitUntil(
                () -> passage().readBytes() >= atLeast,
                "받은 바이트가 " + atLeast + "에 이르지 못했다: " + passage().readBytes());
    }

    static void awaitUntil(final BooleanSupplier condition, final String failure) {
        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Fixtures.TIMEOUT_MS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError(failure);
            }

            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    void stop() {
        if (controlledPassage != null) {
            controlledPassage.release();
            controlledPassage.unlimitWrites();
            controlledPassage.releaseWrites();
        }
        connection.abort();
        try {
            connection
                    .closed()
                    .toCompletionStage(HANDLERS)
                    .toCompletableFuture()
                    .get(Fixtures.TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (owner != null) {
                owner.shutdown().get(Fixtures.TIMEOUT_MS, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError("연결이 " + Fixtures.TIMEOUT_MS + "ms 안에 정리되지 않았다", e);
        }
    }

    @Override
    public void close() {
        stop();
    }
}
