package io.github.ppzxc.strand.netty.internal;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Creates and configures TLS engines for Netty connections.
@NullMarked
public final class TlsEngines {
    public static final String ALPN_IDENTIFIER = "strand";

    private static final List<String> PROTOCOL_ORDER = Arrays.asList("TLSv1.3", "TLSv1.2");
    private static final AlpnHooks SYSTEM = AlpnHooks.detect();

    private TlsEngines() {}

    static final class AlpnHooks {
        private final @Nullable Method setter;
        private final @Nullable Method getter;

        AlpnHooks(final @Nullable Method setter, final @Nullable Method getter) {
            this.setter = setter;
            this.getter = getter;
        }

        static AlpnHooks detect() {
            return new AlpnHooks(
                    method(SSLParameters.class, "setApplicationProtocols", String[].class),
                    method(SSLEngine.class, "getApplicationProtocol"));
        }

        static AlpnHooks unsupported() {
            return new AlpnHooks(null, null);
        }

        private static @Nullable Method method(final Class<?> type, final String name, final Class<?>... parameters) {
            Optional<Method> method;
            try {
                method = Optional.of(type.getMethod(name, parameters));
            } catch (NoSuchMethodException e) {
                method = Optional.empty();
            }
            return method.orElse(null);
        }

        boolean supported() {
            return setter != null && getter != null;
        }

        void configure(final SSLParameters parameters) {
            final Method protocolSetter = setter;
            if (protocolSetter == null) {
                throw new IllegalStateException("이 런타임은 ALPN을 지원하지 않는다");
            }
            try {
                protocolSetter.invoke(parameters, (Object) new String[] {ALPN_IDENTIFIER});
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new IllegalStateException("ALPN 식별자를 설정하지 못했다", e);
            }
        }

        @Nullable
        String negotiatedProtocol(final SSLEngine engine) {
            final Method protocolGetter = getter;
            Optional<String> protocol = Optional.empty();
            if (protocolGetter != null) {
                try {
                    final String negotiated = (String) protocolGetter.invoke(engine);
                    if (negotiated != null && !negotiated.isEmpty()) {
                        protocol = Optional.of(negotiated);
                    }
                } catch (IllegalAccessException | InvocationTargetException e) {
                    protocol = Optional.empty();
                }
            }
            return protocol.orElse(null);
        }
    }

    public static boolean alpnSupported() {
        return SYSTEM.supported();
    }

    public static SSLEngine client(final SSLContext context, final String host, final int port) {
        return client(context, host, port, SYSTEM);
    }

    static SSLEngine client(
            final SSLContext context, final String host, final int port, final @Nullable AlpnHooks alpn) {
        final SSLEngine engine = context.createSSLEngine(host, port);
        engine.setUseClientMode(true);
        configure(engine, true, alpn);
        return engine;
    }

    public static SSLEngine clientWithoutAlpn(final SSLContext context, final String host, final int port) {
        return client(context, host, port, null);
    }

    public static SSLEngine server(final SSLContext context) {
        return server(context, SYSTEM);
    }

    static SSLEngine server(final SSLContext context, final @Nullable AlpnHooks alpn) {
        final SSLEngine engine = context.createSSLEngine();
        engine.setUseClientMode(false);
        configure(engine, false, alpn);
        return engine;
    }

    public static SSLEngine serverWithoutAlpn(final SSLContext context) {
        return server(context, null);
    }

    private static void configure(
            final SSLEngine engine, final boolean verifyHostName, final @Nullable AlpnHooks alpn) {
        if (alpn != null && !alpn.supported()) {
            throw new IllegalStateException("이 런타임은 ALPN을 지원하지 않아 strand over TCP의 TLS를 쓸 수 없다");
        }
        final List<String> supported = Arrays.asList(engine.getSupportedProtocols());
        final List<String> enabled = new ArrayList<>(PROTOCOL_ORDER);
        enabled.retainAll(supported);
        if (enabled.isEmpty()) {
            throw new IllegalStateException("TLS 1.2 이상을 지원하는 런타임이 필요하다");
        }
        engine.setEnabledProtocols(enabled.toArray(new String[0]));
        final SSLParameters parameters = engine.getSSLParameters();
        if (verifyHostName) {
            endpointIdentification(parameters);
        }
        if (alpn != null) {
            alpn.configure(parameters);
        }
        engine.setSSLParameters(parameters);
    }

    private static void endpointIdentification(final SSLParameters parameters) {
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
    }

    public static @Nullable String negotiatedProtocol(final SSLEngine engine) {
        return negotiatedProtocol(engine, SYSTEM);
    }

    static @Nullable String negotiatedProtocol(final SSLEngine engine, final AlpnHooks alpn) {
        return alpn.negotiatedProtocol(engine);
    }
}
