package io.github.ppzxc.strand.core.internal;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class OutputProgress {

    private final Outbox outbox;
    private final LivenessTimers timers;
    private final OwnRequestLedger ledger;

    private OutputHold held = OutputHold.NONE;
    private long nextOutputId;
    private int written;
    private long waitId = LivenessTimers.NO_WAIT;
    private boolean disconnected;

    private static final class OutputHold {
        static final OutputHold NONE = new OutputHold(null, null);

        private final Outbox.@Nullable QueueNode selected;

        private final @Nullable EndpointOutput current;

        OutputHold(final Outbox.@Nullable QueueNode selected, final @Nullable EndpointOutput current) {
            this.selected = selected;
            this.current = current;
        }

        @Nullable
        EndpointOutput getCurrent() {
            return current;
        }

        Outbox.QueueNode requireSelected() {
            return Objects.requireNonNull(selected);
        }

        @SuppressWarnings("PMD.CompareObjectsWithEquals")
        @PolicyException(
                rule = "PMD.CompareObjectsWithEquals",
                reason = "The selected output must be the same queue node, not a value-equal node.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean sameSelected(final Outbox.@Nullable QueueNode head) {
            return selected == head;
        }

        boolean hasCurrent() {
            return current != null;
        }

        int remaining(final int written) {
            return Objects.requireNonNull(current).length() - written;
        }
    }

    OutputProgress(final Outbox outbox, final LivenessTimers timers, final OwnRequestLedger ledger) {
        this.outbox = outbox;
        this.timers = timers;
        this.ledger = ledger;
    }

    @Nullable
    EndpointOutput next() {
        if (!disconnected) {
            final Outbox.QueueNode head = outbox.first();
            if (written == 0 && !held.sameSelected(head)) {
                held = hold(head);
            }
        }
        return held.getCurrent();
    }

    void progress(final long outputId, final int count, final long now) {
        final EndpointOutput output = next();
        if (output == null || output.id() != outputId || count < 0 || count > output.length() - written) {
            throw new IllegalArgumentException("유효하지 않은 출력 진행");
        }
        if (count == 0) {
            return;
        }
        if (written == 0) {
            start();
        }
        timers.outputProgressed(now);
        written += count;
        if (written == output.length()) {
            complete(now);
        }
    }

    long writingRemaining() {
        return held.hasCurrent() && written > 0 ? held.remaining(written) : 0;
    }

    boolean isPending() {
        return !disconnected && (written > 0 || outbox.size() > 0);
    }

    void disconnect() {
        disconnected = true;
        held = OutputHold.NONE;
        written = 0;
        waitId = LivenessTimers.NO_WAIT;
        outbox.discard();
    }

    private OutputHold hold(final Outbox.@Nullable QueueNode head) {
        final OutputHold selected;
        if (head == null) {
            selected = OutputHold.NONE;
        } else {
            nextOutputId++;
            selected = new OutputHold(head, new EndpointOutput(nextOutputId, head.message));
        }
        return selected;
    }

    private void start() {
        final Outbox.QueueNode node = held.requireSelected();
        waitId = node.waitId;
        ledger.onWriteStarted(node);
        outbox.removeForWriting(node);
    }

    private void complete(final long now) {
        if (waitId != LivenessTimers.NO_WAIT) {
            timers.started(waitId, now);
            waitId = LivenessTimers.NO_WAIT;
        }
        ledger.onWriteCompleted(held.requireSelected());
        written = 0;
        held = OutputHold.NONE;
    }
}
