package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.core.internal.Certainty;
import io.github.ppzxc.strand.nio.Listener;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import io.github.ppzxc.strand.nio.NioStrandServer;
import io.github.ppzxc.strand.nio.PassageWrapped;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class PartialWriteObservation {

    private static final long WRITE_WAIT_SEC = 5;
    private static final long WRITE_RESUME_MAX = 1_000_000;
    private static final int DELIVERY_COUNT = 1;

    public static final class Result {
        private final int statusCode;
        private final Certainty certaintyValue;
        private final List<byte[]> frameList;
        private final int deliveryCount;

        private Result(
                final int statusCode,
                final Certainty certaintyValue,
                final int deliveryCount,
                final List<byte[]> frameList) {
            this.statusCode = statusCode;
            this.certaintyValue = certaintyValue;
            this.frameList = Collections.unmodifiableList(new ArrayList<>(frameList));
            this.deliveryCount = deliveryCount;
        }

        public int status() {
            return statusCode;
        }

        public Certainty certainty() {
            return certaintyValue;
        }

        public List<byte[]> frames() {
            return frameList;
        }

        public int resultDeliveries() {
            return deliveryCount;
        }
    }

    private PartialWriteObservation() {}

    public static Result cancelAfterPartialWrite(final int type, final byte[] payload, final int initialWriteLimit)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final ExecutorService executor = NioTestSupport.newExecutor("partial-write-observer");
        final BlockingQueue<ControlledPassage> clientPassages = new LinkedBlockingQueue<>();
        final BlockingQueue<ControlledPassage> serverPassages = new LinkedBlockingQueue<>();
        final PassageWrapping.Wrapper wrapper = wrapper(clientPassages, serverPassages);
        final NioStrandServer server = openServer(executor, wrapper);
        final NioStrandClient client = openClient(executor, wrapper);
        try {
            return observe(server, client, clientPassages, serverPassages, type, payload, initialWriteLimit);
        } finally {
            client.shutdown();
            server.shutdown();
            executor.shutdownNow();
        }
    }

    private static PassageWrapping.Wrapper wrapper(
            final BlockingQueue<ControlledPassage> clientPassages,
            final BlockingQueue<ControlledPassage> serverPassages) {
        return (side, passage) -> {
            final ControlledPassage controlled = new ControlledPassage(passage);
            (side == PassageWrapping.Side.CLIENT ? clientPassages : serverPassages).add(controlled);
            return controlled;
        };
    }

    private static NioStrandServer openServer(final ExecutorService executor, final PassageWrapping.Wrapper wrapper) {
        return PassageWrapped.server(NioTestSupport.serverBuilder(executor), wrapper)
                .handler(request -> {})
                .build();
    }

    private static NioStrandClient openClient(final ExecutorService executor, final PassageWrapping.Wrapper wrapper) {
        return PassageWrapped.client(NioTestSupport.clientBuilder(executor), wrapper)
                .build();
    }

    private static Result observe(
            final NioStrandServer server,
            final NioStrandClient client,
            final BlockingQueue<ControlledPassage> clientPassages,
            final BlockingQueue<ControlledPassage> serverPassages,
            final int type,
            final byte[] payload,
            final int initialWriteLimit)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = server.listen(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                .toCompletableFuture()
                .get(WRITE_WAIT_SEC, TimeUnit.SECONDS);
        final NioStrandConnection connection = client.connect(new InetSocketAddress(
                        InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort()))
                .toCompletableFuture()
                .get(WRITE_WAIT_SEC, TimeUnit.SECONDS);
        final ControlledPassage clientPassage = requireClient(clientPassages);
        final int firstWrittenFrame = clientPassage.writtenFrames().size();
        final AtomicInteger deliveryCount = new AtomicInteger();
        final RequestResult result =
                cancelPartial(clientPassage, connection, type, payload, initialWriteLimit, deliveryCount);
        awaitFrames(clientPassage, firstWrittenFrame + 2);
        return finish(clientPassage, serverPassages, type, firstWrittenFrame, result, deliveryCount);
    }

    private static ControlledPassage requireClient(final BlockingQueue<ControlledPassage> clientPassages)
            throws InterruptedException {
        final ControlledPassage clientPassage = clientPassages.poll(WRITE_WAIT_SEC, TimeUnit.SECONDS);
        if (clientPassage == null) {
            throw new AssertionError("client passage was not wrapped");
        }
        return clientPassage;
    }

    private static RequestResult cancelPartial(
            final ControlledPassage clientPassage,
            final NioStrandConnection connection,
            final int type,
            final byte[] payload,
            final int initialWriteLimit,
            final AtomicInteger deliveryCount)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        clientPassage.writeCapacity(initialWriteLimit);
        final RequestHandle handle = connection.request(Request.of(type, payload));
        final CompletableFuture<@Nullable Void> deliveryObserved = new CompletableFuture<>();
        handle.result().observe(ignored -> {
            deliveryCount.incrementAndGet();
            deliveryObserved.complete(null);
        });
        if (!clientPassage.awaitBlockedWrites(1)) {
            throw new AssertionError("NIO writer did not block after the partial request write");
        }
        handle.cancel();
        deliveryObserved.get(WRITE_WAIT_SEC, TimeUnit.SECONDS);
        final RequestResult result = handle.result().resultNow();
        clientPassage.addWriteCapacity(WRITE_RESUME_MAX);
        return result;
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "Connection shutdown owns and closes both passage endpoints; the caller closes the client, server, and executor after this observation returns.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Result finish(
            final ControlledPassage clientPassage,
            final BlockingQueue<ControlledPassage> serverPassages,
            final int type,
            final int firstWrittenFrame,
            final RequestResult result,
            final AtomicInteger deliveryCount)
            throws InterruptedException {
        final ControlledPassage serverPassage = serverPassages.poll(WRITE_WAIT_SEC, TimeUnit.SECONDS);
        if (serverPassage == null || !awaitRead(serverPassage, type)) {
            throw new AssertionError("peer did not receive the completed request frame");
        }
        if (deliveryCount.get() != DELIVERY_COUNT) {
            throw new AssertionError("request result was delivered " + deliveryCount.get() + " times");
        }
        final List<byte[]> frameList = new ArrayList<>();
        final List<ControlledPassage.Frame> written = clientPassage.writtenFrames();
        for (final ControlledPassage.Frame frame : written.subList(firstWrittenFrame, written.size())) {
            frameList.add(frame.bytes());
        }
        return new Result(
                result.status(), Certainty.valueOf(result.certainty().name()), deliveryCount.get(), frameList);
    }

    private static boolean awaitRead(final ControlledPassage passage, final int type) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WRITE_WAIT_SEC);
        boolean found = false;
        while (!found && System.nanoTime() < limit) {
            for (final ControlledPassage.Frame frame : passage.readFrames()) {
                if (frame.type() == type) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                TimeUnit.MILLISECONDS.sleep(2);
            }
        }
        return found;
    }

    private static void awaitFrames(final ControlledPassage passage, final int count) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WRITE_WAIT_SEC);
        while (passage.writtenFrames().size() < count) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("completed request frame and RESET were not both written");
            }
            TimeUnit.MILLISECONDS.sleep(2);
        }
    }
}
