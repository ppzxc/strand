package io.github.ppzxc.strand.nio;

import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class NioSecurity {
    private final @Nullable SSLContext tlsContextValue;

    private NioSecurity(final @Nullable SSLContext tlsContext) {
        this.tlsContextValue = tlsContext;
    }

    public static NioSecurity tls(final SSLContext context) {
        return new NioSecurity(Objects.requireNonNull(context, "context"));
    }

    public static NioSecurity externallySecured() {
        return new NioSecurity(null);
    }

    @Nullable
    SSLContext tlsContext() {
        return tlsContextValue;
    }
}
