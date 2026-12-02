package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class WsPeer implements AutoCloseable {
    private final Socket socket;
    private final InputStream input;
    private final EndpointDriver driver;
    private final List<Event> receivedEvents = new CopyOnWriteArrayList<>();
    private final List<RawWebSocket.Frame> controlFrames = new CopyOnWriteArrayList<>();
    private final List<RawWebSocket.Frame> receivedTexts = new CopyOnWriteArrayList<>();
    private final List<byte[]> binaryPayloads = new CopyOnWriteArrayList<>();
    private final List<String> arrivalLog = new CopyOnWriteArrayList<>();

    private final AtomicBoolean peerEnded = new AtomicBoolean();
    private final AtomicBoolean silent = new AtomicBoolean();
    private final boolean autoPump;

    private WsPeer(final Socket socket, final InputStream input, final EndpointConfig config, final boolean autoPump) {
        this.socket = socket;
        this.input = input;
        this.autoPump = autoPump;
        this.driver = EndpointDriver.create(Endpoint.client(config))
                .anonymousOnly(OptionalLong.empty())
                .space(CollectionSpace.of(1 << 16, 1 << 16))
                .eventBatch(1024)
                .eagerEvents(true)
                .messageChannel(true);
        final Thread thread = new Thread(this::readLoop, "ws-peer");
        thread.setDaemon(true);
        thread.start();
    }

    static WsPeer connect(final int port, final String path)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return connect(port, path, EndpointConfig.defaults().maxConcurrentStreams(8), true);
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.UseTryWithResources"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The socket transfers to the returned WsPeer on success and closes in the failure path.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UseTryWithResources",
            reason = "The socket transfers to the returned WsPeer on success and must remain open.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static WsPeer connect(final int port, final String path, final EndpointConfig config, final boolean sendPreface)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Socket socket = new Socket(InetAddress.getLoopbackAddress(), port);
        boolean transferred = false;
        try {
            socket.setTcpNoDelay(true);
            final String key = RawWebSocket.newKey();
            socket.getOutputStream()
                    .write(RawWebSocket.upgradeRequest(path, "localhost:" + port, key, "strand")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            final InputStream input = socket.getInputStream();
            final String response = RawWebSocket.readHeaders(input);
            if (!response.startsWith("HTTP/1.1 101")
                    || !RawWebSocket.acceptFor(key).equals(RawWebSocket.header(response, "sec-websocket-accept"))
                    || !Objects.equals(RawWebSocket.header(response, "sec-websocket-protocol"), "strand")) {
                throw new AssertionError("업그레이드가 기대와 다르다:\n" + response);
            }
            final WsPeer peer = new WsPeer(socket, input, config, sendPreface);
            if (sendPreface) {
                peer.pump();
            }
            transferred = true;
            return peer;
        } finally {
            if (!transferred) {
                socket.close();
            }
        }
    }

    private void readLoop() {
        try {
            for (; ; ) {
                final RawWebSocket.Frame frame = RawWebSocket.read(input);
                arrivalLog.add(describe(frame));
                switch (frame.opcode) {
                    case RawWebSocket.BINARY:
                        binaryPayloads.add(frame.payload);
                        if (autoPump && !silent.get()) {
                            synchronized (this) {
                                driver.receiveUnit(frame.payload);
                                receivedEvents.addAll(driver.takeEvents());
                                pump();
                            }
                        }
                        break;
                    case RawWebSocket.TEXT:
                        receivedTexts.add(frame);
                        break;
                    default:
                        controlFrames.add(frame);
                        break;
                }
            }
        } catch (IOException e) {
            peerEnded.set(true);
        }
    }

    private static String describe(final RawWebSocket.Frame frame) {
        final String description;
        switch (frame.opcode) {
            case RawWebSocket.BINARY:
                description = "BINARY";
                break;
            case RawWebSocket.TEXT:
                description = "TEXT";
                break;
            case RawWebSocket.CLOSE:
                description = "CLOSE:" + frame.closeStatus();
                break;
            case RawWebSocket.PING:
                description = "PING";
                break;
            case RawWebSocket.PONG:
                description = "PONG";
                break;
            default:
                description = "OPCODE:" + frame.opcode;
                break;
        }
        return description;
    }

    void goSilent() {
        silent.set(true);
    }

    List<String> arrivals() {
        return new ArrayList<>(arrivalLog);
    }

    void sendPing(final byte[] payload) throws IOException {
        sendRaw(RawWebSocket.encode(RawWebSocket.PING, true, payload, true));
    }

    synchronized void pump() {
        try {
            for (final OutboundMessage message : driver.flush()) {
                RawWebSocket.write(
                        socket.getOutputStream(),
                        RawWebSocket.encode(RawWebSocket.BINARY, true, message.bytes(), true));
            }
        } catch (IOException e) {
            peerEnded.set(true);
        }
        receivedEvents.addAll(driver.takeEvents());
    }

    synchronized void run(final Consumer<Endpoint> action) {
        action.accept(driver.endpoint());
        pump();
    }

    synchronized List<byte[]> runDetached(final Consumer<Endpoint> action) {
        action.accept(driver.endpoint());
        final List<byte[]> captured = new ArrayList<>();
        for (final OutboundMessage message : driver.flush()) {
            captured.add(message.bytes());
        }
        receivedEvents.addAll(driver.takeEvents());
        return captured;
    }

    synchronized void sendRaw(final byte[] bytes) throws IOException {
        RawWebSocket.write(socket.getOutputStream(), bytes);
    }

    void sendBinary(final byte[] payload) throws IOException {
        sendRaw(RawWebSocket.encode(RawWebSocket.BINARY, true, payload, true));
    }

    void sendText(final String text) throws IOException {
        sendRaw(RawWebSocket.encode(RawWebSocket.TEXT, true, text.getBytes(StandardCharsets.UTF_8), true));
    }

    void sendClose(final int status) throws IOException {
        sendRaw(RawWebSocket.encode(RawWebSocket.CLOSE, true, RawWebSocket.closePayload(status), true));
    }

    void sendFragmented(final byte[] payload, final int parts) throws IOException {
        final int size = (payload.length + parts - 1) / parts;
        for (int i = 0; i < parts; i++) {
            final int from = i * size;
            final int end = Math.min(payload.length, from + size);
            final byte[] piece = Arrays.copyOfRange(payload, from, end);
            final boolean last = i == parts - 1;
            sendRaw(RawWebSocket.encode(i == 0 ? RawWebSocket.BINARY : RawWebSocket.CONTINUATION, last, piece, true));
        }
    }

    List<Event> events() {
        return new ArrayList<>(receivedEvents);
    }

    List<RawWebSocket.Frame> closes() {
        final List<RawWebSocket.Frame> closes = new ArrayList<>();
        for (final RawWebSocket.Frame frame : controlFrames) {
            if (frame.opcode == RawWebSocket.CLOSE) {
                closes.add(frame);
            }
        }
        return closes;
    }

    List<RawWebSocket.Frame> pongs() {
        final List<RawWebSocket.Frame> pongs = new ArrayList<>();
        for (final RawWebSocket.Frame frame : controlFrames) {
            if (frame.opcode == RawWebSocket.PONG) {
                pongs.add(frame);
            }
        }
        return pongs;
    }

    List<byte[]> binaryMessages() {
        return new ArrayList<>(binaryPayloads);
    }

    List<RawWebSocket.Frame> textFrames() {
        return new ArrayList<>(receivedTexts);
    }

    boolean ended() {
        return peerEnded.get();
    }

    Endpoint endpoint() {
        return driver.endpoint();
    }

    boolean sawClosed() {
        return events().stream().anyMatch(event -> event.kind() == Event.Kind.CLOSED);
    }

    static void await(final BooleanSupplier condition)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("기다리던 조건이 15초 안에 이뤄지지 않았다");
            }
            Thread.sleep(5);
        }
    }

    void disconnect() {
        try {
            socket.close();
        } catch (IOException e) {
            peerEnded.set(true);
        }
    }

    @Override
    public void close() {
        disconnect();
    }
}
