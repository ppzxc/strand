package io.github.ppzxc.strand.netty;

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
    private final NettyStrandConnection connectionValue;
    private final IncomingState stateValue;
    private final int typeValue;

    private final byte[] payloadValue;

    private final Extensions extensionsValue;
    private final Result<RequestEnd> endedValue;

    @SuppressWarnings("PMD.ArrayIsStoredDirectly")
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

    public int type() {
        return typeValue;
    }

    public byte[] payload() {
        return payloadValue.clone();
    }

    public Extensions extensions() {
        return extensionsValue;
    }

    public NettyStrandConnection connection() {
        return connectionValue;
    }

    public Result<ResponseAcceptance> respond(final int status, final byte[] body) {
        if (!Status.isValid(status)) {
            throw new IllegalArgumentException("status는 0~16이어야 한다: " + status);
        }
        return engine.respond(this, status, Objects.requireNonNull(body, "body"));
    }

    public Result<RequestEnd> ended() {
        return endedValue;
    }

    IncomingState state() {
        return stateValue;
    }
}
