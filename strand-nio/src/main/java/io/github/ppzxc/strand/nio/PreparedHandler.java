package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

/** Owns a prepared request handler and its disposal action. */
@NullMarked
public final class PreparedHandler {
    private final RequestHandler handlerValue;
    private final Runnable disposal;
    private final AtomicBoolean disposed = new AtomicBoolean();

    private PreparedHandler(final RequestHandler handler, final Runnable disposal) {
        this.handlerValue = handler;
        this.disposal = disposal;
    }

    /** Creates a prepared handler with a disposal action. */
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "of is the standard static-factory name for prepared handlers.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static PreparedHandler of(final RequestHandler handler, final Runnable disposal) {
        return new PreparedHandler(
                Objects.requireNonNull(handler, "handler"), Objects.requireNonNull(disposal, "disposal"));
    }

    /** Creates a prepared handler with no disposal action. */
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "of is the standard static-factory name for prepared handlers.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static PreparedHandler of(final RequestHandler handler) {
        return of(handler, () -> {});
    }

    /** Returns the prepared request handler. */
    public RequestHandler handler() {
        return handlerValue;
    }

    /** Runs the disposal action at most once. */
    public void dispose() {
        if (disposed.compareAndSet(false, true)) {
            disposal.run();
        }
    }
}
