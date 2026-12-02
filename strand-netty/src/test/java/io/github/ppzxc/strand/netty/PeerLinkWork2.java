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
        final List<Event> copy;
        lock.lock();
        try {
            copy = new ArrayList<>(receivedEvents);
        } finally {
            lock.unlock();
        }
        return copy;
    }

    List<Long> requestStreams() {
        lock.lock();
        try {
            final List<Long> streams = new ArrayList<>();
            receivedEvents.stream()
                    .filter(event -> event.kind() == Event.Kind.REQUEST_RECEIVED)
                    .forEach(event -> streams.add(event.streamId()));
            return streams;
        } finally {
            lock.unlock();
        }
    }

    List<long[]> resets() {
        lock.lock();
        try {
            final List<long[]> found = new ArrayList<>();
            receivedEvents.stream()
                    .filter(event -> event.kind() == Event.Kind.REQUEST_RESET)
                    .forEach(event -> found.add(
                            new long[] {event.streamId(), event.resetErrorCode().getAsLong()}));
            return found;
        } finally {
            lock.unlock();
        }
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
