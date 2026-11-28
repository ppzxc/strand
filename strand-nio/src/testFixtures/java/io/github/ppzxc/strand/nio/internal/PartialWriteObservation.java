package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.core.internal.Certainty;
import io.github.ppzxc.strand.nio.Listener;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import io.github.ppzxc.strand.nio.NioStrandServer;
import io.github.ppzxc.strand.nio.PassageWrapped;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class PartialWriteObservation {

    private static final long WRITE_WAIT_SECONDS = 5;
    private static final long RESUME_WRITE_CAPACITY = 1_000_000;

    public static final class Result {
        private final int status;
        private final Certainty certainty;
        private final List<byte[]> frames;
        private final int resultDeliveries;

        private Result(
                final int status, final Certainty certainty, final int resultDeliveries, final List<byte[]> frames) {
            this.status = status;
            this.certainty = certainty;
            this.frames = Collections.unmodifiableList(new ArrayList<>(frames));
            this.resultDeliveries = resultDeliveries;
        }

        public int status() {
            return status;
        }

        public Certainty certainty() {
            return certainty;
        }

        public List<byte[]> frames() {
            return frames;
        }

        public int resultDeliveries() {
            return resultDeliveries;
        }
    }

    private PartialWriteObservation() {}

    public static Result cancelAfterPartialWrite(final int type, final byte[] payload, final int initialWriteCapacity)
            throws Exception {
        final ExecutorService executor = TestNio.newExecutor("partial-write-observer");
        final BlockingQueue<ControlledPassage> clientPassages = new LinkedBlockingQueue<>();
        final BlockingQueue<ControlledPassage> serverPassages = new LinkedBlockingQueue<>();
        final PassageWrapping.Wrapper wrapper = (side, passage) -> {
            final ControlledPassage controlled = new ControlledPassage(passage);
            (side == PassageWrapping.Side.CLIENT ? clientPassages : serverPassages).add(controlled);
            return controlled;
        };
        final NioStrandServer server = PassageWrapped.server(TestNio.serverBuilder(executor), wrapper)
                .handler(request -> {})
                .build();
        final NioStrandClient client =
                PassageWrapped.client(TestNio.clientBuilder(executor), wrapper).build();
        try {
            final Listener listener = server.listen(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                    .toCompletableFuture()
                    .get(WRITE_WAIT_SECONDS, TimeUnit.SECONDS);
            final NioStrandConnection connection = client.connect(new InetSocketAddress(
                            InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort()))
                    .toCompletableFuture()
                    .get(WRITE_WAIT_SECONDS, TimeUnit.SECONDS);
            final ControlledPassage clientPassage = clientPassages.poll(WRITE_WAIT_SECONDS, TimeUnit.SECONDS);
            if (clientPassage == null) {
                throw new AssertionError("client passage was not wrapped");
            }

            final int firstWrittenFrame = clientPassage.writtenFrames().size();
            clientPassage.writeCapacity(initialWriteCapacity);
            final RequestHandle handle = connection.request(Request.of(type, payload));
            final AtomicInteger resultDeliveries = new AtomicInteger();
            final CompletableFuture<Void> deliveryObserved = new CompletableFuture<>();
            handle.result().observe(ignored -> {
                resultDeliveries.incrementAndGet();
                deliveryObserved.complete(null);
            });
            if (!clientPassage.awaitBlockedWrites(1)) {
                throw new AssertionError("NIO writer did not block after the partial request write");
            }
            handle.cancel();
            deliveryObserved.get(WRITE_WAIT_SECONDS, TimeUnit.SECONDS);
            final RequestResult result = handle.result().resultNow();
            clientPassage.addWriteCapacity(RESUME_WRITE_CAPACITY);
            awaitFrames(clientPassage, firstWrittenFrame + 2);

            final ControlledPassage serverPassage = serverPassages.poll(WRITE_WAIT_SECONDS, TimeUnit.SECONDS);
            if (serverPassage == null || !awaitRead(serverPassage, type)) {
                throw new AssertionError("peer did not receive the completed request frame");
            }
            if (resultDeliveries.get() != 1) {
                throw new AssertionError("request result was delivered " + resultDeliveries.get() + " times");
            }
            final List<byte[]> frames = new ArrayList<>();
            final List<ControlledPassage.Frame> written = clientPassage.writtenFrames();
            for (final ControlledPassage.Frame frame : written.subList(firstWrittenFrame, written.size())) {
                frames.add(frame.bytes());
            }
            return new Result(
                    result.status(), Certainty.valueOf(result.certainty().name()), resultDeliveries.get(), frames);
        } finally {
            client.shutdown();
            server.shutdown();
            executor.shutdownNow();
        }
    }

    private static boolean awaitRead(final ControlledPassage passage, final int type) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WRITE_WAIT_SECONDS);
        while (System.nanoTime() < limit) {
            for (final ControlledPassage.Frame frame : passage.readFrames()) {
                if (frame.type() == type) {
                    return true;
                }
            }
            Thread.sleep(2);
        }
        return false;
    }

    private static void awaitFrames(final ControlledPassage passage, final int count) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WRITE_WAIT_SECONDS);
        while (passage.writtenFrames().size() < count) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("completed request frame and RESET were not both written");
            }
            Thread.sleep(2);
        }
    }
}
