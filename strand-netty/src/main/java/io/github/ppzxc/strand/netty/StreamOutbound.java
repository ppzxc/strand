package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import io.netty.buffer.ByteBuf;
import java.io.IOException;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class StreamOutbound implements Outbound {
    private final EngineState state;
    private final ConnectionParams params;
    private final RequestBudgets requestBudgets;
    private final Endpoint endpoint;
    private final @Nullable TlsPipe tls;

    private Optional<EndpointOutput> writing = Optional.empty();
    private byte[] writingBytes;
    private int stepRemaining;

    private int writingOffset;

    private Optional<ByteBuf> writingBuffer = Optional.empty();

    StreamOutbound(
            final EngineState state,
            final ConnectionParams params,
            final RequestBudgets requestBudgets,
            final Endpoint endpoint,
            final @Nullable TlsPipe tls) {
        this.state = state;
        this.params = params;
        this.requestBudgets = requestBudgets;
        this.endpoint = endpoint;
        this.tls = tls;
        writingBytes = ConnectionEngine.EMPTY;
    }

    @Override
    public boolean write() throws IOException {
        boolean progressed = false;
        boolean open = true;
        boolean result = true;
        while (open) {
            final EndpointOutput output = endpoint.nextOutput();
            if (output == null) {
                release();
                requestBudgets.returnAllHeldBytes();
                open = false;
            } else {
                final int count = emit(output);
                if (count > 0) {
                    progressed = true;
                }
                if (count == 0 || (tls == null && count < stepRemaining)) {
                    result = progressed;
                    open = false;
                }
            }
        }
        return result;
    }

    private int emit(final EndpointOutput output) throws IOException {
        if (!writing.isPresent() || writing.get().id() != output.id()) {
            release();
            writing = Optional.of(output);
            writingBytes = output.readOnlyBytes();
            writingOffset = 0;
            if (tls == null) {
                final ByteBuf buffer = params.allocateDirectBuffer(writingBytes.length);
                buffer.writeBytes(writingBytes);
                writingBuffer = Optional.of(buffer);
            }
        }
        stepRemaining = writingBytes.length - writingOffset;
        final int count = writeSome(stepRemaining);
        if (count > 0) {
            endpoint.outputProgress(output.id(), count);
            writingOffset += count;
            if (writingOffset == writingBytes.length) {
                release();
            }
        }
        return count;
    }

    private int writeSome(final int remaining) throws IOException {
        if (tls != null) {
            return tls.writePlain(writingBytes, writingOffset, remaining);
        }
        final ByteBuf buffer = writingBuffer.get();
        final int count = state.currentChannel().writeAttempt(buffer.nioBuffer());
        buffer.skipBytes(count);
        return count;
    }

    @Override
    public boolean pending() {
        return writing.isPresent() || endpoint.nextOutput() != null;
    }

    @Override
    public boolean writingNow() {
        return writing.isPresent();
    }

    @Override
    public boolean isWriting(final long streamId) {
        return writing.isPresent() && writing.get().applicationStreamId() == streamId;
    }

    @Override
    public boolean finishClose(CloseReason reason) {
        return true;
    }

    @Override
    public void release() {
        final Optional<EndpointOutput> released = writing;
        writing = Optional.empty();
        writingBytes = ConnectionEngine.EMPTY;
        if (released.isPresent()) {
            requestBudgets.returnHeldBytes(released.get().applicationStreamId());
        }
        if (writingBuffer.isPresent()) {
            final ByteBuf buffer = writingBuffer.get();
            writingBuffer = Optional.empty();
            buffer.release();
        }
    }
}
