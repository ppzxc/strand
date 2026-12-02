package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.PolicyException;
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
import java.util.function.IntUnaryOperator;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Peers observe bytes through ControlledPassage and share NioTestSupport executors from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class WirePeer implements AutoCloseable {

    static final ExecutorService HANDLERS = NioTestSupport.newExecutor("integration-handler");

    static final String REQUEST_RECEIVED = "REQUEST_RECEIVED";
    static final String RESULT = "RESULT";
    static final String CLOSED = "CLOSED";

    private final TransportWire.Connection connection;
    private final TransportWire.@Nullable Client owner;
    private final @Nullable ControlledPassage controlledPassage;
    final WirePeerEvents events;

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
        this.events = new WirePeerEvents(this, inbox);
        connection.closed().observe(events::onClosed);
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

    OptionalLong authenticated() {
        return connection.credentialLifetime();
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
