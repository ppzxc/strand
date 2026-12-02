package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.ResultCompletion;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class IncomingState {
    final long streamId;
    final long reservedBytes;
    final ResultCompletion<RequestEnd> ended;
    boolean responded;
    private final AtomicBoolean responding = new AtomicBoolean();

    private final ReentrantLock lock = new ReentrantLock();
    private boolean countReturned;
    private boolean bytesReturned;
    private boolean settled;

    IncomingState(final long streamId, final long reservedBytes, final ResultCompletion<RequestEnd> ended) {
        this.streamId = streamId;
        this.reservedBytes = reservedBytes;
        this.ended = ended;
    }

    boolean tryStartResponding() {
        return responding.compareAndSet(false, true);
    }

    void stopResponding() {
        responding.set(false);
    }

    @Nullable
    ResponseAcceptance endedAcceptance() {
        ResponseAcceptance acceptance = null;
        if (ended.isDone()) {
            acceptance = ended.resultNow().isResponseAccepted()
                    ? ResponseAcceptance.alreadyResponded()
                    : ResponseAcceptance.requestEnded();
        }
        return acceptance;
    }

    void finish(final RequestEnd end) {
        ended.complete(end);
    }

    boolean claimCountReturn() {
        lock.lock();
        try {
            final boolean claimed = !countReturned;
            if (claimed) {
                countReturned = true;
            }
            return claimed;
        } finally {
            lock.unlock();
        }
    }

    void handlerSettled() {
        lock.lock();
        try {
            settled = true;
        } finally {
            lock.unlock();
        }
    }

    boolean claimBytesReturn() {
        lock.lock();
        try {
            final boolean claimed = !bytesReturned && countReturned && settled;
            if (claimed) {
                bytesReturned = true;
            }
            return claimed;
        } finally {
            lock.unlock();
        }
    }
}
