package io.github.ppzxc.strand.nio;

import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.Nullable;

public final class NioSecurity {
    private final @Nullable SSLContext tlsContextValue;
    private final boolean clientAuth;

    private NioSecurity(final @Nullable SSLContext tlsContext, final boolean clientAuth) {
        this.tlsContextValue = tlsContext;
        this.clientAuth = clientAuth;
    }

    public static NioSecurity tls(final SSLContext context) {
        return new NioSecurity(Objects.requireNonNull(context, "context"), false);
    }

    public static NioSecurity mutualTls(final SSLContext context) {
        return new NioSecurity(Objects.requireNonNull(context, "context"), true);
    }

    public static NioSecurity externallySecured() {
        return new NioSecurity(null, false);
    }

    @Nullable
    SSLContext tlsContext() {
        return tlsContextValue;
    }

    boolean requiresClientAuth() {
        return clientAuth;
    }
}
