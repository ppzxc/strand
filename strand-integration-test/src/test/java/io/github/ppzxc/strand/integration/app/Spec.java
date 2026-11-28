package io.github.ppzxc.strand.integration.app;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;

final class Spec {
    long perConnection = 8;
    long owner = 8;
    long connections = 4;
    long preparing = -1;
    long ownerIncomingCount = -1;
    long ownerOutgoingCount = -1;
    long connectionHandlerTasks = -1;
    long ownerHandlerTasks = -1;
    long perConnectionObservations = 64;
    long ownerObservations = -1;
    long maxFrameSize = EndpointConfig.DEFAULT_MAX_FRAME_SIZE;
    long bodyBytes = 1 << 20;
    long ownerBodyBytes = 1 << 24;

    Spec perConnection(final long value) {
        this.perConnection = value;
        return this;
    }

    Spec owner(final long value) {
        this.owner = value;
        return this;
    }

    Spec connections(final long value) {
        this.connections = value;
        return this;
    }

    Spec preparing(final long value) {
        this.preparing = value;
        return this;
    }

    Spec ownerOutgoingCount(final long value) {
        this.ownerOutgoingCount = value;
        return this;
    }

    Spec ownerIncomingCount(final long value) {
        this.ownerIncomingCount = value;
        return this;
    }

    Spec observations(final long perConnection, final long owner) {
        this.perConnectionObservations = perConnection;
        this.ownerObservations = owner;
        return this;
    }

    Spec bodyBytes(final long perConnection, final long owner) {
        this.bodyBytes = perConnection;
        this.ownerBodyBytes = owner;
        return this;
    }

    Spec connectionHandlerTasks(final long value) {
        this.connectionHandlerTasks = value;
        return this;
    }

    ResourceLimits build(final long[] min) {
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(perConnection, bodyBytes)
                        .incomingRequests(perConnection, bodyBytes)
                        .responseBytes(bodyBytes)
                        .handlerTasks(connectionHandlerTasks < 0 ? perConnection : connectionHandlerTasks)
                        .observations(perConnectionObservations)
                        .preparationBytes(1 << 16)
                        .progressBytes(min[0], min[1], min[2], min[3], min[4], min[5])
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(preparing < 0 ? connections : preparing)
                        .totalConnections(connections)
                        .preparationTasks(connections, connections, connections)
                        .outgoingRequests(
                                ownerOutgoingCount < 0 ? owner * connections : ownerOutgoingCount, ownerBodyBytes)
                        .incomingRequests(
                                ownerIncomingCount < 0 ? owner * connections : ownerIncomingCount, ownerBodyBytes)
                        .responseBytes(ownerBodyBytes)
                        .handlerTasks(ownerHandlerTasks < 0 ? owner * connections : ownerHandlerTasks)
                        .observations(ownerObservations < 0 ? 64 * connections : ownerObservations)
                        .preparationBytes(1 << 20)
                        .progressBytes(
                                min[0] * connections,
                                min[1] * connections,
                                min[2] * connections,
                                min[3] * connections,
                                min[4] * connections,
                                min[5] * connections)
                        .build())
                .build();
    }
}
