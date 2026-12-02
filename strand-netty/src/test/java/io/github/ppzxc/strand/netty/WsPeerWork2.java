package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
class WsPeerWork2 extends WsPeerWork {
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

    static String describe(final RawWebSocket.Frame frame) {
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

    void pump() {
        lock.lock();
        try {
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
        } finally {
            lock.unlock();
        }
    }

    List<byte[]> runDetached(final Consumer<Endpoint> action) {
        lock.lock();
        try {
            final List<byte[]> captured = new ArrayList<>();
            action.accept(driver.endpoint());
            for (final OutboundMessage message : driver.flush()) {
                captured.add(message.bytes());
            }
            receivedEvents.addAll(driver.takeEvents());
            return captured;
        } finally {
            lock.unlock();
        }
    }

    void sendRaw(final byte[] bytes) throws IOException {
        lock.lock();
        try {
            RawWebSocket.write(socket.getOutputStream(), bytes);
        } finally {
            lock.unlock();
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
}
