package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Event;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

final class PeerEventLog {
    private final List<Event> receivedEvents = new ArrayList<>();
    private final ReentrantLock lock;

    PeerEventLog(final ReentrantLock lock) {
        this.lock = lock;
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
}
