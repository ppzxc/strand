package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;

final class LastWordsPeer implements AutoCloseable {
    static final int OVER_OUTPUT_SLOTS = 200;

    private final ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
    private final CountDownLatch asked = new CountDownLatch(1);
    private final CountDownLatch allowed = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);
    private final Endpoint endpoint = Endpoint.server(EndpointConfig.defaults());
    private final LastWordsWire wire;
    private final int pings;
    private final Ending ending;

    @FunctionalInterface
    interface Ending {
        void write(LastWordsWire wire) throws IOException;
    }

    LastWordsPeer(final boolean secured, final int pings, final Ending ending) throws IOException {
        this.wire = new LastWordsWire(secured);
        this.pings = pings;
        this.ending = ending;
        final Thread thread = new Thread(this::serve, "last-words-peer");
        thread.setDaemon(true);
        thread.start();
    }

    InetSocketAddress address() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort());
    }

    void awaitRequest() {
        AppSupport.await(asked);
    }

    void speak() {
        allowed.countDown();
    }

    private void serve() {
        try (Socket socket = listener.accept()) {
            final InputStream input = socket.getInputStream();
            final byte[] buffer = new byte[16 * 1024];
            boolean answered = false;
            while (!answered) {
                final byte[] received = wire.receive(Arrays.copyOf(buffer, input.read(buffer)));
                answered = answer(received);
                socket.getOutputStream().write(wire.take());
            }
            AppSupport.await(released);
        } catch (IOException e) {
            released.countDown();
        }
    }

    private boolean answer(final byte[] received) throws IOException {
        boolean answered = false;
        for (final Event event : EndpointFeed.receive(endpoint, received)) {
            if (event.kind() == Event.Kind.REQUEST_RECEIVED) {
                respond(event.streamId());
                answered = true;
            }
        }
        for (EndpointOutput output = endpoint.nextOutput(); output != null; output = endpoint.nextOutput()) {
            wire.sendMessage(output.bytes());
            endpoint.outputProgress(output.id(), output.length());
        }
        if (answered) {
            ending.write(wire);
        }
        return answered;
    }

    private void respond(final long streamId) {
        asked.countDown();
        AppSupport.await(allowed);
        final byte[] payload = new byte[8];
        for (int i = 0; i < pings; i++) {
            endpoint.ping(payload);
        }
        endpoint.respond(streamId, Status.OK, payload);
    }

    @Override
    public void close() throws IOException {
        allowed.countDown();
        released.countDown();
        listener.close();
    }
}
