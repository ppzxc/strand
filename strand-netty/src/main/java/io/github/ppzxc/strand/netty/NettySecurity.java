package io.github.ppzxc.strand.netty;

import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class NettySecurity {
    private final @Nullable SSLContext context;

    private NettySecurity(final @Nullable SSLContext tlsContext) {
        this.context = tlsContext;
    }

    public static NettySecurity tls(final SSLContext context) {
        return new NettySecurity(Objects.requireNonNull(context, "context"));
    }

    public static NettySecurity externallySecured() {
        return new NettySecurity(null);
    }

    @Nullable
    SSLContext tlsContext() {
        return context;
    }
}
