package io.github.ppzxc.strand.netty;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class PreparedHandler {
    private final RequestHandler requestHandler;
    private final Runnable disposal;
    private final AtomicBoolean disposed = new AtomicBoolean();

    private PreparedHandler(final RequestHandler handler, final Runnable disposal) {
        this.requestHandler = handler;
        this.disposal = disposal;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    public static PreparedHandler of(final RequestHandler handler, final Runnable disposal) {
        return new PreparedHandler(
                Objects.requireNonNull(handler, "handler"), Objects.requireNonNull(disposal, "disposal"));
    }

    @SuppressWarnings("PMD.ShortMethodName")
    public static PreparedHandler of(final RequestHandler handler) {
        return of(handler, () -> {});
    }

    public RequestHandler handler() {
        return requestHandler;
    }

    public void dispose() {
        if (disposed.compareAndSet(false, true)) {
            disposal.run();
        }
    }
}
