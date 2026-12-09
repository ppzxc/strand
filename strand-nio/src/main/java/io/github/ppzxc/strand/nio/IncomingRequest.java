package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.core.internal.Status;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class IncomingRequest {
    private final ConnectionEngine engine;
    private final NioStrandConnection connectionValue;
    private final IncomingState incomingState;
    private final int requestType;
    private final byte[] payloadBytes;
    private final Extensions requestExtensions;
    private final Result<RequestEnd> endedResult;

    @SuppressWarnings("PMD.ArrayIsStoredDirectly")
    IncomingRequest(
            final ConnectionEngine engine,
            final NioStrandConnection connectionValue,
            final IncomingState incomingState,
            final int requestType,
            final Extensions requestExtensions,
            final byte[] payloadBytes,
            final ResultCompletion<RequestEnd> endedResult) {
        this.engine = engine;
        this.connectionValue = connectionValue;
        this.incomingState = incomingState;
        this.requestType = requestType;
        this.requestExtensions = requestExtensions;
        this.payloadBytes = payloadBytes;
        this.endedResult = endedResult.asResult();
    }

    public int type() {
        return requestType;
    }

    public byte[] payload() {
        return payloadBytes.clone();
    }

    public Extensions extensions() {
        return requestExtensions;
    }

    public NioStrandConnection connection() {
        return connectionValue;
    }

    public Result<ResponseAcceptance> respond(final int status, final byte[] body) {
        if (!Status.isValid(status)) {
            throw new IllegalArgumentException("status는 0~16이어야 한다: " + status);
        }
        return engine.respond(this, status, Objects.requireNonNull(body, "body"));
    }

    public Result<RequestEnd> ended() {
        return endedResult;
    }

    IncomingState state() {
        return incomingState;
    }
}
