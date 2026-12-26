package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.TlsEngines;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import io.github.ppzxc.strand.netty.internal.WireFactory;
import io.netty.util.NetUtil;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.regex.Pattern;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class TransportOpener {
    private static final Pattern QUOTED_ESCAPE = Pattern.compile("%25(?=[0-9A-Fa-f]{2})");

    private TransportOpener() {}

    static Endpoint openEndpoint(final ConnectionParams params) {
        final Endpoint opened;
        if (params.role() == ConnectionParams.Role.CLIENT) {
            opened = Endpoint.client(params.config);
        } else {
            opened = Endpoint.server(params.config);
        }
        return opened;
    }

    static @Nullable TlsPipe openTls(final ConnectionParams params, final @Nullable StrandChannel transport)
            throws IOException {
        final ConnectionParams.TlsSettings security = params.tlsSettings();
        TlsPipe opened = null;
        if (security != null) {
            if (transport == null) {
                throw new IOException("연결 채널이 없다");
            }
            final boolean alpn = !params.isWebSocketTransport();
            opened = new TlsPipe(
                    newEngine(params, security, alpn), security.sizes, params.allocator, transport::writeAttempt, alpn);
        }
        return opened;
    }

    static @Nullable MessageWire openWire(final ConnectionParams params) throws IOException {
        if (!params.isWebSocketTransport()) {
            return null;
        }
        final MessageWire wire = createWire(params, params.transport);
        if (params.role() == ConnectionParams.Role.CLIENT) {
            wire.start();
        }
        return wire;
    }

    private static SSLEngine newEngine(
            final ConnectionParams params, final ConnectionParams.TlsSettings security, final boolean alpn) {
        final SSLEngine engine;
        if (params.role() == ConnectionParams.Role.CLIENT) {
            final String host = Objects.requireNonNull(security.clientHost);
            engine = alpn
                    ? TlsEngines.client(security.context, host, security.clientPort)
                    : TlsEngines.clientWithoutAlpn(security.context, host, security.clientPort);
        } else if (alpn) {
            engine = TlsEngines.server(security.context);
        } else {
            engine = TlsEngines.serverWithoutAlpn(security.context);
        }
        if (params.role() == ConnectionParams.Role.SERVER && security.clientAuth) {
            engine.setNeedClientAuth(true);
        }
        return engine;
    }

    private static MessageWire createWire(final ConnectionParams params, final Transport transport) throws IOException {
        final int maxMessage = (int) params.maxFrameSize;
        final String path = Objects.requireNonNull(transport.path());
        final MessageWire wire;
        if (params.role() == ConnectionParams.Role.SERVER) {
            wire = WireFactory.server(path, maxMessage);
        } else {
            final InetSocketAddress target = (InetSocketAddress) params.peerAddress();
            final String authority = NetUtil.toSocketAddressString(target.getHostString(), target.getPort());
            try {
                final URI quoted = new URI(params.hasTls() ? "wss" : "ws", authority, path, null, null);
                final String address =
                        QUOTED_ESCAPE.matcher(quoted.toASCIIString()).replaceAll("%");
                wire = WireFactory.client(new URI(address), maxMessage, transport.headers());
            } catch (URISyntaxException e) {
                throw new IOException("연결 주소로 WebSocket 주소를 만들 수 없다: " + target, e);
            }
        }
        return wire;
    }
}
