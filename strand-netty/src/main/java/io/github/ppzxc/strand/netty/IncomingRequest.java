package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.core.internal.Status;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Represents a request received by a Netty server.
@NullMarked
public final class IncomingRequest {
    private final ConnectionEngine engine;
    private final NettyStrandConnection connectionValue;
    private final IncomingState stateValue;
    private final int typeValue;

    private final byte[] payloadValue;

    private final Extensions extensionsValue;
    private final Result<RequestEnd> endedValue;

    @SuppressWarnings("PMD.ArrayIsStoredDirectly")
    @PolicyException(
            rule = "PMD.ArrayIsStoredDirectly",
            reason = "The decoded event transfers its owned body here, and payload() returns a defensive copy.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    IncomingRequest(
            final ConnectionEngine engine,
            final NettyStrandConnection connection,
            final IncomingState state,
            final int type,
            final Extensions extensions,
            final byte[] payload,
            final ResultCompletion<RequestEnd> ended) {
        this.engine = engine;
        this.connectionValue = connection;
        this.stateValue = state;
        this.typeValue = type;
        this.extensionsValue = extensions;
        this.payloadValue = payload;
        this.endedValue = ended.asResult();
    }

    /// Returns this request's message type.
    public int type() {
        return typeValue;
    }

    /// Returns a copy of this request's payload.
    public byte[] payload() {
        return payloadValue.clone();
    }

    /// Returns extensions attached to this request.
    public Extensions extensions() {
        return extensionsValue;
    }

    /// Returns the connection that received this request.
    public NettyStrandConnection connection() {
        return connectionValue;
    }

    /// Responds to this request with the supplied status and body.
    public Result<ResponseAcceptance> respond(final int status, final byte[] body) {
        if (!Status.isValid(status)) {
            throw new IllegalArgumentException("status는 0~16이어야 한다: " + status);
        }
        return engine.respond(this, status, Objects.requireNonNull(body, "body"));
    }

    /// Returns the result that completes when this request ends.
    public Result<RequestEnd> ended() {
        return endedValue;
    }

    IncomingState state() {
        return stateValue;
    }
}
