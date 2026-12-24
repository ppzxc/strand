package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.TlsEngines;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import io.github.ppzxc.strand.netty.internal.WireFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePipes extends EnginePart5 {
    EnginePipes(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    class LoopCore {
        final Endpoint coreEndpoint;
        final @Nullable TlsPipe tls;
        final Inbound inbound;
        final Outbound outbound;

        final long origin;
        long lastElapsed;

        boolean finished;

        boolean abandoned;

        boolean closedSeen;

        boolean transportGone;

        boolean outputShutdown;
        boolean closeStarted;

        long finishDeadline;

        boolean blocked;

        boolean reading = true;

        @Nullable
        Throwable ioFailure;

        @Nullable
        Throwable endCause;

        Optional<ScheduledFuture<?>> timer = Optional.empty();
        long timerAtNanos;

        @Nullable
        CloseReason closeReason;

        @SuppressFBWarnings(
                value = "CT_CONSTRUCTOR_THROW",
                justification =
                        "Endpoint, TLS, and WebSocket setup throw IOException before this loop is published, and LoopA must extend this type.")
        LoopCore() throws IOException {
            this.origin = connectionParams.nanoTime();
            this.coreEndpoint = openEndpoint();
            early.attach(this.coreEndpoint);
            this.tls = openTls();
            final MessageWire wire = openWire();
            if (wire == null) {
                this.outbound =
                        new StreamOutbound(EnginePipes.this, connectionParams, requestBudgets, coreEndpoint, tls);
                this.inbound = new StreamInbound(this, coreEndpoint, outbound, collectionSpace);
            } else {
                this.outbound = new MessageOutbound(EnginePipes.this, requestBudgets, coreEndpoint, tls, wire);
                this.inbound =
                        new MessageInbound(this, EnginePipes.this, coreEndpoint, outbound, collectionSpace, wire);
            }
        }

        private Endpoint openEndpoint() {
            final Endpoint opened;
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                opened = Endpoint.client(connectionParams.config);
            } else {
                opened = Endpoint.server(connectionParams.config);
            }
            return opened;
        }

        private @Nullable TlsPipe openTls() throws IOException {
            final ConnectionParams.TlsSettings security = connectionParams.tlsSettings();
            TlsPipe opened = null;
            if (security != null) {
                final StrandChannel transport = channel.get();
                if (transport == null) {
                    throw new IOException("연결 채널이 없다");
                }
                final boolean alpn = !connectionParams.isWebSocketTransport();
                opened = new TlsPipe(
                        newEngine(security, alpn),
                        security.sizes,
                        connectionParams.allocator,
                        transport::writeAttempt,
                        alpn);
            }
            return opened;
        }

        private SSLEngine newEngine(final ConnectionParams.TlsSettings security, final boolean alpn) {
            final SSLEngine engine;
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                final String host = Objects.requireNonNull(security.clientHost);
                engine = alpn
                        ? TlsEngines.client(security.context, host, security.clientPort)
                        : TlsEngines.clientWithoutAlpn(security.context, host, security.clientPort);
            } else if (alpn) {
                engine = TlsEngines.server(security.context);
            } else {
                engine = TlsEngines.serverWithoutAlpn(security.context);
            }
            return engine;
        }

        private @Nullable MessageWire openWire() throws IOException {
            if (!connectionParams.isWebSocketTransport()) {
                return null;
            }
            final MessageWire wire = createWire();
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                wire.start();
            }
            return wire;
        }

        private MessageWire createWire() throws IOException {
            final int maxMessage = (int) connectionParams.maxFrameSize;
            final String path = Objects.requireNonNull(connectionParams.webSocketPath());
            final MessageWire wire;
            if (connectionParams.role() == ConnectionParams.Role.SERVER) {
                wire = WireFactory.server(path, maxMessage);
            } else {
                final InetSocketAddress target = (InetSocketAddress) connectionParams.peerAddress();
                try {
                    final URI uri = new URI(
                            connectionParams.hasTls() ? "wss" : "ws",
                            null,
                            target.getHostString(),
                            target.getPort(),
                            path,
                            null,
                            null);
                    wire = WireFactory.client(uri, maxMessage);
                } catch (URISyntaxException e) {
                    throw new IOException("연결 주소로 WebSocket 주소를 만들 수 없다: " + target, e);
                }
            }
            return wire;
        }

        boolean writeOutputs() throws IOException {
            return outbound.write();
        }

        void transportFailed(final Throwable cause) {
            transportGone = true;
            if (closedSeen) {
                finished = true;
                return;
            }
            if (ioFailure == null) {
                ioFailure = cause;
            }
            coreEndpoint.disconnect();
        }

        boolean isTransportGone() {
            return transportGone;
        }

        boolean isAbandoned() {
            return abandoned;
        }

        boolean isClosedSeen() {
            return closedSeen;
        }

        void collectEvents() {
            throw new IllegalStateException("collectEvents");
        }
    }
}
