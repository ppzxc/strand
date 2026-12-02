package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigControls {
    private final EngineRigPassageControl passage;
    private final EngineRigGateControl gate;
    private final EngineRigPeerControl peer;
    private final EngineRigPeerWire wire;
    private final EngineRigConnectionControl connection;
    private final EngineRigClockControl clock;
    private final EngineRigDriver driverAccess;

    EngineRigControls(
            final AppFixture fixture,
            final InMemoryPassage clientPassage,
            final EngineRigGatedPassage gatedPassage,
            final OwnerBudgets owner,
            final Endpoint peerEndpoint,
            final NioStrandConnection connection,
            final CompletableFuture<NioStrandConnection> ready,
            final InMemoryPassage peerPassage,
            final AtomicLong clock) {
        this.passage = new EngineRigPassageControl(clientPassage);
        this.gate = new EngineRigGateControl(gatedPassage);
        this.peer = new EngineRigPeerControl(fixture, peerEndpoint, connection);
        this.wire = new EngineRigPeerWire(peerPassage, peerEndpoint);
        this.connection = new EngineRigConnectionControl(fixture, connection, owner);
        this.clock = new EngineRigClockControl(clock, clientPassage);
        this.driverAccess = new EngineRigDriver(clientPassage, connection, ready, wire);
    }

    EngineRigPassageControl passageControl() {
        return passage;
    }

    EngineRigGateControl gateControl() {
        return gate;
    }

    EngineRigPeerControl peerControl() {
        return peer;
    }

    EngineRigPeerWire peerWire() {
        return wire;
    }

    EngineRigConnectionControl connectionControl() {
        return connection;
    }

    EngineRigClockControl clockControl() {
        return clock;
    }

    EngineRigDriver driver() {
        return driverAccess;
    }
}
