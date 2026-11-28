package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Extensions;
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
    private final NettyStrandConnection connection;
    private final IncomingState state;
    private final int type;
    private final byte[] payload;
    private final Extensions extensions;
    private final ResultCompletion<RequestEnd> ended;

    IncomingRequest(
            final ConnectionEngine engine,
            final NettyStrandConnection connection,
            final IncomingState state,
            final int type,
            final Extensions extensions,
            final byte[] payload,
            final ResultCompletion<RequestEnd> ended) {
        this.engine = engine;
        this.connection = connection;
        this.state = state;
        this.type = type;
        this.extensions = extensions;
        this.payload = payload;
        this.ended = ended;
    }

    public int type() {
        return type;
    }

    public byte[] payload() {
        return payload.clone();
    }

    public Extensions extensions() {
        return extensions;
    }

    public NettyStrandConnection connection() {
        return connection;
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
        return ended;
    }

    IncomingState state() {
        return state;
    }
}
