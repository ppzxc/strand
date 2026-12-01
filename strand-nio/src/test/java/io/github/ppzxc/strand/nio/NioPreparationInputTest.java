package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Resource;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NioPreparationInputTest {
    private static final int HELLO = 0x0001;
    private static final int PING = 0x0002;
    private static final int CLOSE = 0x0003;
    private static final int AUTH = 0x0005;
    private static final int ACK = 0x01;
    private static final int PROTOCOL_ERROR = 1;

    private final List<Runnable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        for (final Runnable closeable : closeables) {
            closeable.run();
        }
    }

    private static void awaitTrue(final BooleanSupplier condition)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            TimeUnit.MILLISECONDS.sleep(10);
        }
    }

    private static byte[] frame(final int type, final int flags, final long streamId, final byte[] payload) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final int length = 16 + payload.length;
        out.write(length >>> 24);
        out.write(length >>> 16);
        out.write(length >>> 8);
        out.write(length);
        out.write(type >>> 8);
        out.write(type);
        out.write(flags);
        out.write(0);
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (streamId >>> shift));
        }
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(payload, 0, payload.length);
        return out.toByteArray();
    }

    private static final class RawPeer implements AutoCloseable {
        private final Socket socket;
        private final DataInputStream input;
        private final OutputStream out;

        RawPeer(final InetSocketAddress address) throws IOException {
            socket = new Socket(address.getAddress(), address.getPort());
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            input = new DataInputStream(socket.getInputStream());
            out = socket.getOutputStream();
        }

        void write(final byte[] bytes) throws IOException {
            out.write(bytes);
            out.flush();
        }

        void handshakeAndAuthenticate() throws IOException {
            write(new byte[] {(byte) 0xC0, (byte) 0xDE, 0x53, 0x54, 0x52, 0x30, 0x00, 0x00});
            write(frame(HELLO, 0, 0, new byte[0]));
            readUntil(HELLO, 0);
            write(frame(HELLO, ACK, 0, new byte[0]));
            final byte[] mechanism = "TOKEN".getBytes(StandardCharsets.US_ASCII);
            final byte[] creds = "secret".getBytes(StandardCharsets.UTF_8);
            final ByteArrayOutputStream payload = new ByteArrayOutputStream();
            payload.write(mechanism.length);
            payload.write(mechanism, 0, mechanism.length);
            payload.write(creds, 0, creds.length);
            write(frame(AUTH, 0, 0, payload.toByteArray()));
            readUntil(AUTH, ACK);
        }

        byte[] readUntil(final int type, final int flags) throws IOException {
            byte[] matched = new byte[0];
            boolean done = false;
            while (!done) {
                final byte[] frame = readFrame();
                if (frame.length == 0) {
                    matched = frame;
                    done = true;
                } else {
                    final int gotType = ((frame[4] & 0xFF) << 8) | (frame[5] & 0xFF);
                    if (gotType == type && (frame[6] & 0xFF) == flags) {
                        matched = frame;
                        done = true;
                    }
                }
            }
            return matched;
        }

        byte[] readFrame() throws IOException {
            final byte[] head = new byte[4];
            boolean ended = false;
            try {
                input.readFully(head);
            } catch (EOFException e) {
                ended = true;
            }
            byte[] frame = new byte[0];
            if (!ended) {
                final int length = ((head[0] & 0xFF) << 24)
                        | ((head[1] & 0xFF) << 16)
                        | ((head[2] & 0xFF) << 8)
                        | (head[3] & 0xFF);
                frame = new byte[4 + length];
                System.arraycopy(head, 0, frame, 0, 4);
                input.readFully(frame, 4, length);
            }
            return frame;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static final class BlockedFactoryServer {
        final AppFixture fixture;
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch factoryRelease = new CountDownLatch(1);
        final CountDownLatch handled = new CountDownLatch(1);
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NioStrandServer server;
        final InetSocketAddress address;

        BlockedFactoryServer(final List<Runnable> closeables)
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            fixture = AppFixtureFactory.plain();
            closeables.add(fixture::close);
            server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handlerFactory(connection -> {
                        factoryEntered.countDown();
                        factoryRelease.await();
                        return PreparedHandler.of(request -> handled.countDown());
                    })
                    .onConnectionFailure(failures::add)
                    .build();
            final Listener listener = AppFixtureSupport.get(server.listen(AppFixtureSupport.anyLoopback()));
            closeables.add(listener::close);
            address = AppFixtureSupport.loopback(listener);
        }

        boolean awaitFactory() throws InterruptedException {
            return factoryEntered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        }

        boolean awaitHandled(final long timeout, final TimeUnit unit) throws InterruptedException {
            return handled.await(timeout, unit);
        }

        @Nullable
        PreparationFailure pollFailure(final long timeout, final TimeUnit unit) throws InterruptedException {
            return failures.poll(timeout, unit);
        }

        long currentUsage(final Resource resource) {
            return server.resourceUsage(resource).current();
        }

        void releaseFactory() {
            factoryRelease.countDown();
        }
    }

    @Test
    void aPingDuringPreparationIsAcknowledgedAndARequestBeforeTheHandlerIsHeldUntilItIsActivated()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockedFactoryServer blocked = new BlockedFactoryServer(closeables);
        try (RawPeer peer = new RawPeer(blocked.address)) {
            peer.handshakeAndAuthenticate();
            if (!blocked.awaitFactory()) {
                throw new AssertionError("handler factory did not start");
            }

            final byte[] pingPayload = {1, 2, 3, 4, 5, 6, 7, 8};
            peer.write(frame(PING, 0, 0, pingPayload));
            final byte[] ack = peer.readUntil(PING, ACK);
            peer.write(frame(0x0100, 0, 1, new byte[0]));

            softly.assertThat(ack).isNotEmpty();
            softly.assertThat(Arrays.copyOfRange(ack, 20, 28)).containsExactly(pingPayload);

            softly.assertThat(blocked.awaitHandled(300, TimeUnit.MILLISECONDS)).isFalse();
            softly.assertThat(blocked.pollFailure(300, TimeUnit.MILLISECONDS)).isNull();
            softly.assertThat(blocked.currentUsage(Resource.PREPARING_CONNECTIONS))
                    .isEqualTo(1);
            blocked.releaseFactory();
            softly.assertThat(blocked.awaitHandled(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isTrue();
            softly.assertAll();
        }
    }

    @Test
    void aSecondAuthDuringPreparationIsAConnectionErrorThatFailsThePreparation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockedFactoryServer blocked = new BlockedFactoryServer(closeables);
        try (RawPeer peer = new RawPeer(blocked.address)) {
            peer.handshakeAndAuthenticate();
            if (!blocked.awaitFactory()) {
                throw new AssertionError("handler factory did not start");
            }

            peer.write(frame(AUTH, 0, 0, new byte[] {1, 'X'}));
            final byte[] close = peer.readUntil(CLOSE, 0);

            softly.assertThat(close).isNotEmpty();
            softly.assertThat(close[23] & 0xFF).isEqualTo(PROTOCOL_ERROR);
            final PreparationFailure failure = Objects.requireNonNull(
                    blocked.pollFailure(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS),
                    "preparation failure did not arrive");
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
            awaitTrue(() -> blocked.currentUsage(Resource.TOTAL_CONNECTIONS) == 0);

            softly.assertThat(blocked.currentUsage(Resource.FACTORY_TASKS)).isEqualTo(1);
            blocked.releaseFactory();
            awaitTrue(() -> blocked.currentUsage(Resource.FACTORY_TASKS) == 0);
            softly.assertAll();
        }
    }

    @Test
    void aCloseDuringPreparationFailsThePreparationAtTheFactoryStage()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockedFactoryServer blocked = new BlockedFactoryServer(closeables);
        try (RawPeer peer = new RawPeer(blocked.address)) {
            peer.handshakeAndAuthenticate();
            if (!blocked.awaitFactory()) {
                throw new AssertionError("handler factory did not start");
            }

            final ByteArrayOutputStream payload = new ByteArrayOutputStream();
            payload.write(new byte[12]);
            peer.write(frame(CLOSE, 0, 0, payload.toByteArray()));

            final PreparationFailure failure = Objects.requireNonNull(
                    blocked.pollFailure(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS),
                    "preparation failure did not arrive");
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
            softly.assertThat(failure.cause()).isInstanceOf(ConnectionEndedException.class);
            awaitTrue(() -> blocked.currentUsage(Resource.PREPARING_CONNECTIONS) == 0);
            blocked.releaseFactory();
            softly.assertAll();
        }
    }
}
