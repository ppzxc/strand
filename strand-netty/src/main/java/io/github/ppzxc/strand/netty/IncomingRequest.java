package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.core.internal.Status;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public final class IncomingRequest {
    private final IncomingRequests requests;
    private final NettyStrandConnection connectionValue;
    private final IncomingState stateValue;
    private final int typeValue;

    private final byte[] payloadValue;

    private final Extensions extensionsValue;
    private final Result<RequestEnd> endedValue;
    private final LongSupplier elapsedNanos;

    @SuppressWarnings("PMD.ArrayIsStoredDirectly")
    IncomingRequest(
            final IncomingRequests requests,
            final NettyStrandConnection connection,
            final IncomingState state,
            final int type,
            final Extensions extensions,
            final byte[] payload,
            final ResultCompletion<RequestEnd> ended,
            final LongSupplier elapsedNanos) {
        this.requests = requests;
        this.connectionValue = connection;
        this.stateValue = state;
        this.typeValue = type;
        this.extensionsValue = extensions;
        this.payloadValue = payload;
        this.endedValue = ended.asResult();
        this.elapsedNanos = elapsedNanos;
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

    public Optional<Duration> remainingTime() {
        final OptionalLong timeout = extensionsValue.timeoutMillis();
        return timeout.isPresent() ? Optional.of(remainingOf(timeout.getAsLong())) : Optional.empty();
    }

    private Duration remainingOf(final long timeoutMillis) {
        return Duration.ofNanos(Math.max(0, TimeUnit.MILLISECONDS.toNanos(timeoutMillis) - elapsedNanos.getAsLong()));
    }

    public NettyStrandConnection connection() {
        return connectionValue;
    }

    public Result<ResponseAcceptance> respond(final int status, final byte[] body) {
        if (!Status.isValid(status)) {
            throw new IllegalArgumentException("status는 0~16이어야 한다: " + status);
        }
        return requests.respond(this, status, Objects.requireNonNull(body, "body"));
    }

    public Result<RequestEnd> ended() {
        return endedValue;
    }

    IncomingState state() {
        return stateValue;
    }
}
