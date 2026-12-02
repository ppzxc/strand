package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
class PeerLinkWork2 extends PeerLinkWork {
    void writeRaw(final byte[] bytes) throws IOException {
        lock.lock();
        try {
            final OutputStream out = socket.getOutputStream();
            out.write(bytes);
            out.flush();
        } finally {
            lock.unlock();
        }
    }

    void appendEvents(final List<Event> received) {
        lock.lock();
        try {
            receivedEvents.addAll(received);
        } finally {
            lock.unlock();
        }
    }

    List<Event> events() {
        lock.lock();
        final List<Event> copy;
        try {
            copy = new ArrayList<>(receivedEvents);
        } finally {
            lock.unlock();
        }
        return copy;
    }

    List<Long> requestStreams() {
        lock.lock();
        final List<Long> streams = new ArrayList<>();
        try {
            receivedEvents.stream()
                    .filter(event -> event.kind() == Event.Kind.REQUEST_RECEIVED)
                    .forEach(event -> streams.add(event.streamId()));
        } finally {
            lock.unlock();
        }
        return streams;
    }

    List<long[]> resets() {
        lock.lock();
        final List<long[]> found = new ArrayList<>();
        try {
            receivedEvents.stream()
                    .filter(event -> event.kind() == Event.Kind.REQUEST_RESET)
                    .forEach(event -> found.add(
                            new long[] {event.streamId(), event.resetErrorCode().getAsLong()}));
        } finally {
            lock.unlock();
        }
        return found;
    }

    boolean ended() {
        return connectionEnded.get();
    }

    void disconnect() {
        try {
            socket.close();
        } catch (IOException e) {
            connectionEnded.set(true);
        }
    }

    static byte[] copyPrefix(final byte[] buffer, final int count) {
        final byte[] chunk = new byte[count];
        System.arraycopy(buffer, 0, chunk, 0, count);
        return chunk;
    }
}
