package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

/// Holds a handler prepared for one connection.
@NullMarked
public final class PreparedHandler {
    private final RequestHandler requestHandler;
    private final Runnable disposal;
    private final AtomicBoolean disposed = new AtomicBoolean();

    private PreparedHandler(final RequestHandler handler, final Runnable disposal) {
        this.requestHandler = handler;
        this.disposal = disposal;
    }

    /// Creates a prepared handler with a disposal action.
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static PreparedHandler of(final RequestHandler handler, final Runnable disposal) {
        return new PreparedHandler(
                Objects.requireNonNull(handler, "handler"), Objects.requireNonNull(disposal, "disposal"));
    }

    /// Creates a prepared handler with a no-op disposal action.
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static PreparedHandler of(final RequestHandler handler) {
        return of(handler, () -> {});
    }

    /// Returns the request handler to invoke.
    public RequestHandler handler() {
        return requestHandler;
    }

    /// Disposes this handler once.
    public void dispose() {
        if (disposed.compareAndSet(false, true)) {
            disposal.run();
        }
    }
}
