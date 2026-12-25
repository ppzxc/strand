package io.github.ppzxc.strand.netty;

import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.Nullable;

public final class NettySecurity {
    private final @Nullable SSLContext context;
    private final boolean clientAuth;

    private NettySecurity(final @Nullable SSLContext tlsContext, final boolean clientAuth) {
        this.context = tlsContext;
        this.clientAuth = clientAuth;
    }

    public static NettySecurity tls(final SSLContext context) {
        return new NettySecurity(Objects.requireNonNull(context, "context"), false);
    }

    public static NettySecurity mutualTls(final SSLContext context) {
        return new NettySecurity(Objects.requireNonNull(context, "context"), true);
    }

    public static NettySecurity externallySecured() {
        return new NettySecurity(null, false);
    }

    @Nullable
    SSLContext tlsContext() {
        return context;
    }

    boolean requiresClientAuth() {
        return clientAuth;
    }
}
