package io.github.ppzxc.strand.nio;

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
    private final ConnectionEngine engine;
    private final NioStrandConnection connectionValue;
    private final IncomingState incomingState;
    private final int requestType;
    private final byte[] payloadBytes;
    private final Extensions requestExtensions;
    private final Result<RequestEnd> endedResult;
    private final LongSupplier elapsedNanos;

    @SuppressWarnings("PMD.ArrayIsStoredDirectly")
    IncomingRequest(
            final ConnectionEngine engine,
            final NioStrandConnection connectionValue,
            final IncomingState incomingState,
            final int requestType,
            final Extensions requestExtensions,
            final byte[] payloadBytes,
            final ResultCompletion<RequestEnd> endedResult,
            final LongSupplier elapsedNanos) {
        this.engine = engine;
        this.connectionValue = connectionValue;
        this.incomingState = incomingState;
        this.requestType = requestType;
        this.requestExtensions = requestExtensions;
        this.payloadBytes = payloadBytes;
        this.endedResult = endedResult.asResult();
        this.elapsedNanos = elapsedNanos;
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

    public Optional<Duration> remainingTime() {
        final OptionalLong timeout = requestExtensions.timeoutMillis();
        return timeout.isPresent() ? Optional.of(remainingOf(timeout.getAsLong())) : Optional.empty();
    }

    private Duration remainingOf(final long timeoutMillis) {
        return Duration.ofNanos(Math.max(0, TimeUnit.MILLISECONDS.toNanos(timeoutMillis) - elapsedNanos.getAsLong()));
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
