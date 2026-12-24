package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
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
            this.coreEndpoint = TransportOpener.openEndpoint(connectionParams);
            early.attach(this.coreEndpoint);
            this.tls = TransportOpener.openTls(connectionParams, channel.get());
            final MessageWire wire = TransportOpener.openWire(connectionParams);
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
