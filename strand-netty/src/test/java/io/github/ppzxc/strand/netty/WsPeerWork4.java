package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
class WsPeerWork4 extends WsPeerWork3 implements AutoCloseable {
    void readLoop() {
        try {
            for (; ; ) {
                final RawWebSocket.Frame frame = RawWebSocket.read(input);
                arrivalLog.add(describe(frame));
                switch (frame.opcode) {
                    case RawWebSocket.BINARY:
                        binaryPayloads.add(frame.payload);
                        if (autoPump && !silent.get()) {
                            lock.lock();
                            try {
                                driver.receiveUnit(frame.payload);
                                receivedEvents.addAll(driver.takeEvents());
                                pump();
                            } finally {
                                lock.unlock();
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

    void sendPing(final byte[] payload) throws IOException {
        sendRaw(RawWebSocket.encode(RawWebSocket.PING, true, payload, true));
    }

    void run(final Consumer<Endpoint> action) {
        lock.lock();
        try {
            action.accept(driver.endpoint());
            pump();
        } finally {
            lock.unlock();
        }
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

    boolean sawClosed() {
        return events().stream().anyMatch(event -> event.kind() == Event.Kind.CLOSED);
    }

    @Override
    public void close() {
        disconnect();
    }
}
