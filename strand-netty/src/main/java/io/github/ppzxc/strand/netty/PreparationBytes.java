package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Preparation byte reservations are held in netty.internal connection budgets.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class PreparationBytes {
    private final ReentrantLock lock = new ReentrantLock();
    private final ConnectionBudgets budgets;
    private long held;

    PreparationBytes(final ConnectionBudgets budgets) {
        this.budgets = budgets;
    }

    boolean tryReserve(final long bytes) {
        lock.lock();
        try {
            final boolean reserved = budgets.tryReserve(Resource.PREPARATION_BYTES, bytes);
            if (reserved) {
                held += bytes;
            }
            return reserved;
        } finally {
            lock.unlock();
        }
    }

    void release(final long bytes) {
        lock.lock();
        try {
            if (bytes > 0) {
                budgets.release(Resource.PREPARATION_BYTES, bytes);
                held -= bytes;
            }
        } finally {
            lock.unlock();
        }
    }

    void releaseAll() {
        lock.lock();
        try {
            if (held > 0) {
                budgets.release(Resource.PREPARATION_BYTES, held);
                held = 0;
            }
        } finally {
            lock.unlock();
        }
    }
}
