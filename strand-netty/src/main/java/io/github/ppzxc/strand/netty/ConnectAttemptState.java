package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ConnectAttemptState {
    private boolean cancelRequested;
    private boolean confirmed;
    private @Nullable ConnectionEngine engine;

    @SuppressWarnings("PMD.OnlyOneReturn")
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason =
                    "The synchronized exits distinguish confirmed from repeated cancellation without invoking the engine under the lock.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    boolean cancel() {
        final ConnectionEngine target;
        synchronized (this) {
            if (confirmed) {
                return false;
            }
            if (cancelRequested) {
                return true;
            }
            cancelRequested = true;
            target = engine;
        }
        if (target != null) {
            target.cancelAttempt();
        }
        return true;
    }

    void bind(final ConnectionEngine value) {
        final boolean pending;
        synchronized (this) {
            engine = value;
            pending = cancelRequested;
        }
        if (pending) {
            value.cancelAttempt();
        }
    }

    synchronized void confirm() {
        confirmed = true;
    }
}
