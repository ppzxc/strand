package io.github.ppzxc.strand.nio;

import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Configures authentication and TLS for NIO connections. */
@NullMarked
public final class NioSecurity {
    private final @Nullable SSLContext tlsContextValue;

    private NioSecurity(final @Nullable SSLContext tlsContext) {
        this.tlsContextValue = tlsContext;
    }

    /** Creates a security configuration that uses the supplied TLS context. */
    public static NioSecurity tls(final SSLContext context) {
        return new NioSecurity(Objects.requireNonNull(context, "context"));
    }

    /** Creates a configuration for connections secured outside this transport. */
    public static NioSecurity externallySecured() {
        return new NioSecurity(null);
    }

    @Nullable
    SSLContext tlsContext() {
        return tlsContextValue;
    }
}
