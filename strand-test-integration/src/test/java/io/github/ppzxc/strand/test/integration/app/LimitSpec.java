package io.github.ppzxc.strand.test.integration.app;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class LimitSpec {
    long requestLimit = 8;
    long ownerLimit = 8;
    long connectionLimit = 4;
    long preparingLimit = -1;
    long ownerInRequests = -1;
    long ownerOutRequests = -1;
    long connHandlerLimit = -1;
    long ownerHandlerTasks = -1;
    long connObservations = 64;
    long ownerObservations = -1;
    long maxFrameSize = EndpointConfig.DEFAULT_FRAME_SIZE;
    long bodyByteLimit = 1 << 20;
    long ownerBodyBytes = 1 << 24;

    @CanIgnoreReturnValue
    LimitSpec perConnection(final long value) {
        this.requestLimit = value;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec owner(final long value) {
        this.ownerLimit = value;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec connections(final long value) {
        this.connectionLimit = value;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec preparing(final long value) {
        this.preparingLimit = value;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec ownerOutgoingCount(final long value) {
        this.ownerOutRequests = value;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec ownerIncomingCount(final long value) {
        this.ownerInRequests = value;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec observations(final long perConnection, final long owner) {
        this.connObservations = perConnection;
        this.ownerObservations = owner;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec bodyBytes(final long perConnection, final long owner) {
        this.bodyByteLimit = perConnection;
        this.ownerBodyBytes = owner;
        return this;
    }

    @CanIgnoreReturnValue
    LimitSpec connectionHandlerTasks(final long value) {
        this.connHandlerLimit = value;
        return this;
    }

    ResourceLimits build(final long... min) {
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(requestLimit, bodyByteLimit)
                        .incomingRequests(requestLimit, bodyByteLimit)
                        .responseBytes(bodyByteLimit)
                        .handlerTasks(connHandlerLimit < 0 ? requestLimit : connHandlerLimit)
                        .observations(connObservations)
                        .preparationBytes(1 << 16)
                        .progressBytes(min[0], min[1], min[2], min[3], min[4], min[5])
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(preparingLimit < 0 ? connectionLimit : preparingLimit)
                        .totalConnections(connectionLimit)
                        .preparationTasks(connectionLimit, connectionLimit, connectionLimit)
                        .outgoingRequests(
                                ownerOutRequests < 0 ? ownerLimit * connectionLimit : ownerOutRequests, ownerBodyBytes)
                        .incomingRequests(
                                ownerInRequests < 0 ? ownerLimit * connectionLimit : ownerInRequests, ownerBodyBytes)
                        .responseBytes(ownerBodyBytes)
                        .handlerTasks(ownerHandlerTasks < 0 ? ownerLimit * connectionLimit : ownerHandlerTasks)
                        .observations(ownerObservations < 0 ? 64 * connectionLimit : ownerObservations)
                        .preparationBytes(1 << 20)
                        .progressBytes(
                                min[0] * connectionLimit,
                                min[1] * connectionLimit,
                                min[2] * connectionLimit,
                                min[3] * connectionLimit,
                                min[4] * connectionLimit,
                                min[5] * connectionLimit)
                        .build())
                .build();
    }
}
