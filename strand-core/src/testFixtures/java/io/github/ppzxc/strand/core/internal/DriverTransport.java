package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/** Receive, time, and flush steps for an endpoint driver. */
@NullMarked
public abstract class DriverTransport extends DriverSession {
    DriverTransport(final Endpoint endpoint) {
        super(endpoint);
    }

    @Override
    boolean isDriverSession() {
        return true;
    }

    abstract boolean isDriverTransport();

    public void receiveStream(final byte[] bytes) {
        int offset = 0;
        while (offset < bytes.length) {
            final ReceiveProgress progress = endpointUnderTest.receiveBounded(
                    bytes, offset, bytes.length - offset, receiveUnitLimit, collectionSpace);
            offset += progress.consumed();
            if (progress.collectionRequired()) {
                requireCollection(progress.consumed());
            } else {
                afterInput();
                if (progress.consumed() == 0) {
                    break;
                }
            }
        }
        afterInput();
    }

    public void receiveUnit(final byte[] unit) {
        while (true) {
            final ReceiveProgress progress = endpointUnderTest.receiveUnit(unit, 0, unit.length, collectionSpace);
            if (!progress.collectionRequired()) {
                break;
            }
            requireCollection(progress.consumed());
        }
        afterInput();
    }

    public void receiveUnsupportedInput() {
        while (true) {
            final ReceiveProgress progress = endpointUnderTest.receiveUnsupportedInput(collectionSpace);
            if (!progress.collectionRequired()) {
                break;
            }
            requireCollection(progress.consumed());
        }
        afterInput();
    }

    public void advanceMilliseconds(final long milliseconds) {
        if (milliseconds < 0) {
            throw new IllegalArgumentException("경과 시간은 음수일 수 없다: " + milliseconds);
        }
        elapsedNanos += milliseconds * Deadlines.NANOS_PER_MILLI;
        endpointUnderTest.advanceTo(elapsedNanos);
        afterActivity();
    }

    public void settle() {
        afterInput();
    }

    public List<Event> takeEvents() {
        collectEvents();
        final List<Event> taken = new ArrayList<>(events);
        events.clear();
        return taken;
    }

    public List<OutboundMessage> flush() {
        return flush(Long.MAX_VALUE);
    }

    public List<OutboundMessage> flush(final long budgetBytes) {
        final List<OutboundMessage> sent = new ArrayList<>();
        long budget = budgetBytes;
        while (true) {
            final EndpointOutput output = endpointUnderTest.nextOutput();
            if (output == null) {
                break;
            }
            if (messageInput) {
                endpointUnderTest.outputProgress(output.id(), output.length());
                sent.add(output.message());
                continue;
            }
            final int remaining = output.length() - written;
            final int take = (int) Math.min(budget, remaining);
            if (take > 0) {
                endpointUnderTest.outputProgress(output.id(), take);
            }
            budget -= take;
            if (take < remaining) {
                written += take;
                break;
            }
            written = 0;
            sent.add(output.message());
        }
        afterActivity();
        return sent;
    }
}
