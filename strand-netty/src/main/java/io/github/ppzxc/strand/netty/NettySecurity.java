package io.github.ppzxc.strand.netty;

import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Holds TLS settings for a Netty transport.
@NullMarked
public final class NettySecurity {
    private final @Nullable SSLContext tlsContext;

    private NettySecurity(final @Nullable SSLContext tlsContext) {
        this.tlsContext = tlsContext;
    }

    /// Creates TLS settings from an SSL context.
    public static NettySecurity tls(final SSLContext context) {
        return new NettySecurity(Objects.requireNonNull(context, "context"));
    }

    /// Creates settings for a transport secured outside Strand.
    public static NettySecurity externallySecured() {
        return new NettySecurity(null);
    }

    @Nullable
    SSLContext tlsContext() {
        return tlsContext;
    }
}
