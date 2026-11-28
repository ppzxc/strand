package io.github.ppzxc.strand.netty;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

/// Holds a handler prepared for one connection.
@NullMarked
public final class PreparedHandler {
    private final RequestHandler handler;
    private final Runnable disposal;
    private final AtomicBoolean disposed = new AtomicBoolean();

    private PreparedHandler(final RequestHandler handler, final Runnable disposal) {
        this.handler = handler;
        this.disposal = disposal;
    }

    /// Creates a prepared handler with a disposal action.
    public static PreparedHandler of(final RequestHandler handler, final Runnable disposal) {
        return new PreparedHandler(
                Objects.requireNonNull(handler, "handler"), Objects.requireNonNull(disposal, "disposal"));
    }

    /// Creates a prepared handler with a no-op disposal action.
    public static PreparedHandler of(final RequestHandler handler) {
        return of(handler, () -> {});
    }

    /// Returns the request handler to invoke.
    public RequestHandler handler() {
        return handler;
    }

    /// Disposes this handler once.
    public void dispose() {
        if (disposed.compareAndSet(false, true)) {
            disposal.run();
        }
    }
}
