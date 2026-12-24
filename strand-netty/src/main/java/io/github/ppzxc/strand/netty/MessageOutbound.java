package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import io.github.ppzxc.strand.netty.internal.WebSocketStatus;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class MessageOutbound implements Outbound {
    private final EngineState state;
    private final RequestBudgets requestBudgets;
    private final Endpoint endpoint;
    private final @Nullable TlsPipe tls;
    private final MessageWire messages;
    private Optional<byte[]> pendingBytes = Optional.empty();

    private int pendingOffset;

    MessageOutbound(
            final EngineState state,
            final RequestBudgets requestBudgets,
            final Endpoint endpoint,
            final @Nullable TlsPipe tls,
            final MessageWire messages) {
        this.state = state;
        this.requestBudgets = requestBudgets;
        this.endpoint = endpoint;
        this.tls = tls;
        this.messages = messages;
    }

    @Override
    public boolean write() throws IOException {
        boolean progressed = false;
        boolean open = true;
        boolean result = false;
        while (open) {
            final boolean flushed = flush();
            boolean established = false;
            if (flushed) {
                established = messages.established();
            }
            if (flushed && established) {
                final EndpointOutput output = endpoint.nextOutput();
                if (output == null) {
                    requestBudgets.returnAllHeldBytes();
                    result = true;
                    open = false;
                } else {
                    final byte[] frame = output.readOnlyBytes();
                    messages.sendMessage(frame);
                    endpoint.outputProgress(output.id(), frame.length);
                    requestBudgets.returnHeldBytes(output.applicationStreamId());
                    progressed = true;
                }
            } else if (flushed) {
                result = true;
                open = false;
            } else {
                result = progressed;
                open = false;
            }
        }
        return result;
    }

    private boolean flush() throws IOException {
        boolean open = true;
        boolean result = false;
        while (open) {
            byte[] bytes = pendingBytes.orElse(null);
            if (bytes == null) {
                bytes = messages.pollWire();
                if (bytes.length == 0) {
                    result = true;
                    open = false;
                } else {
                    pendingBytes = Optional.of(bytes);
                    pendingOffset = 0;
                }
            }
            if (open) {
                final int remaining = bytes.length - pendingOffset;
                final int count = writeWire(bytes, remaining);
                pendingOffset += count;
                if (pendingOffset == bytes.length) {
                    pendingBytes = Optional.empty();
                } else if (count == 0 || tls == null) {
                    open = false;
                }
            }
        }
        return result;
    }

    private int writeWire(final byte[] bytes, final int remaining) throws IOException {
        final int count;
        if (tls != null) {
            count = tls.writePlain(bytes, pendingOffset, remaining);
        } else {
            count = state.currentChannel().writeAttempt(ByteBuffer.wrap(bytes, pendingOffset, remaining));
        }
        return count;
    }

    @Override
    public boolean pending() {
        return pendingBytes.isPresent()
                || (messages.established() && endpoint.nextOutput() != null)
                || messages.wirePending();
    }

    @Override
    public boolean writingNow() {
        return false;
    }

    @Override
    public boolean isWriting(long streamId) {
        return false;
    }

    @Override
    public boolean finishClose(final CloseReason reason) throws IOException {
        boolean flushed = true;
        if (messages.established()) {
            final int status = WebSocketStatus.of(reason);
            if (status != WebSocketStatus.NONE) {
                messages.sendClose(status);
            }
            flushed = flush();
        }
        return flushed;
    }

    @Override
    public void release() {}
}
