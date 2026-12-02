package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.core.internal.ReceiveProgress;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.TlsEngines;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import io.github.ppzxc.strand.netty.internal.WebSocketStatus;
import io.github.ppzxc.strand.netty.internal.WireFactory;
import io.github.ppzxc.strand.netty.internal.WireMessage;
import io.github.ppzxc.strand.netty.internal.WireUpgradeException;
import io.netty.buffer.ByteBuf;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ScheduledFuture;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal StrandChannel, TLS, and WebSocket wire types.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EnginePipes extends EnginePart5 {
    EnginePipes(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    interface Outbound {
        boolean write() throws IOException;

        boolean pending();

        boolean writingNow();

        boolean isWriting(long streamId);

        boolean finishClose(CloseReason reason) throws IOException;

        void release();
    }

    interface Inbound {
        void offer(byte[] plain);

        void process() throws IOException;

        boolean hasBufferedBytes();

        boolean hasPendingInput();

        PreparationStage stageAfterSecurity();

        boolean upgraded();

        void release();
    }

    class LoopCore {
        final Endpoint coreEndpoint;
        final @Nullable TlsPipe tls;
        final Inbound inbound;
        final Outbound outbound;

        final long origin;
        long lastElapsed;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean finished;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean abandoned;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean closedSeen;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean transportGone;

        boolean outputShutdown;
        boolean closeStarted;

        @SuppressFBWarnings(
                value = "AT_NONATOMIC_64BIT_PRIMITIVE",
                justification = "The Netty EventLoop alone writes and reads finishDeadline.")
        @PolicyException(
                rule = "AT_NONATOMIC_64BIT_PRIMITIVE",
                reason = "The Netty EventLoop alone writes and reads finishDeadline.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        long finishDeadline;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to its owning Netty EventLoop; external callers schedule commands instead of reading it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean blocked;

        boolean reading = true;

        @Nullable
        Throwable ioFailure;

        @Nullable
        Throwable endCause;

        Optional<ScheduledFuture<?>> timer = Optional.empty();
        long timerAtNanos;

        @Nullable
        CloseReason closeReason;

        LoopCore() throws IOException {
            this.origin = connectionParams.nanoTime();
            this.coreEndpoint = openEndpoint();
            loopEndpoint = this.coreEndpoint;
            this.tls = openTls();
            final MessageWire wire = openWire();
            if (wire == null) {
                this.inbound = new StreamInbound();
                this.outbound = new StreamOutbound();
            } else {
                this.inbound = new MessageInbound(wire);
                this.outbound = new MessageOutbound(wire);
            }
        }

        private Endpoint openEndpoint() {
            final Endpoint opened;
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                opened = Endpoint.client(connectionParams.config);
            } else {
                opened = Endpoint.server(connectionParams.config);
            }
            return opened;
        }

        private @Nullable TlsPipe openTls() throws IOException {
            if (connectionParams.tlsSettings() == null) {
                return null;
            }
            final ConnectionParams.TlsSettings security = connectionParams.tlsSettings();
            final boolean alpn = !connectionParams.isWebSocketTransport();
            return new TlsPipe(
                    newEngine(security, alpn),
                    security.sizes,
                    connectionParams.allocator,
                    Objects.requireNonNull(channel.get())::writeAttempt,
                    alpn);
        }

        private SSLEngine newEngine(final ConnectionParams.TlsSettings security, final boolean alpn) {
            final SSLEngine engine;
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                final String host = Objects.requireNonNull(security.clientHost);
                engine = alpn
                        ? TlsEngines.client(security.context, host, security.clientPort)
                        : TlsEngines.clientWithoutAlpn(security.context, host, security.clientPort);
            } else if (alpn) {
                engine = TlsEngines.server(security.context);
            } else {
                engine = TlsEngines.serverWithoutAlpn(security.context);
            }
            return engine;
        }

        private @Nullable MessageWire openWire() throws IOException {
            if (!connectionParams.isWebSocketTransport()) {
                return null;
            }
            final MessageWire wire = createWire();
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                wire.start();
            }
            return wire;
        }

        private MessageWire createWire() throws IOException {
            final int maxMessage = (int) connectionParams.maxFrameSize;
            final String path = Objects.requireNonNull(connectionParams.webSocketPath());
            final MessageWire wire;
            if (connectionParams.role() == ConnectionParams.Role.SERVER) {
                wire = WireFactory.server(path, maxMessage);
            } else {
                final InetSocketAddress target = (InetSocketAddress) connectionParams.peerAddress();
                try {
                    final URI uri = new URI(
                            connectionParams.hasTls() ? "wss" : "ws",
                            null,
                            target.getHostString(),
                            target.getPort(),
                            path,
                            null,
                            null);
                    wire = WireFactory.client(uri, maxMessage);
                } catch (URISyntaxException e) {
                    throw new IOException("연결 주소로 WebSocket 주소를 만들 수 없다: " + target, e);
                }
            }
            return wire;
        }

        boolean writeOutputs() throws IOException {
            return outbound.write();
        }

        void transportFailed(final Throwable cause) {
            transportGone = true;
            if (closedSeen) {
                finished = true;
                return;
            }
            if (ioFailure == null) {
                ioFailure = cause;
            }
            coreEndpoint.disconnect();
        }

        void collectEvents() {
            throw new IllegalStateException("collectEvents");
        }

        private final class StreamInbound implements Inbound {

            private final Queue<byte[]> inputQueue;
            private byte[] input;

            @SuppressFBWarnings(
                    value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                    justification = "StreamInbound.offer and process run on the same owning Netty EventLoop.")
            @PolicyException(
                    rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                    reason = "StreamInbound.offer and process run on the same owning Netty EventLoop.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @PolicyException(
                    rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                    reason = "StreamInbound.offer and process run on the same owning Netty EventLoop.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            private int inputPos;

            StreamInbound() {
                inputQueue = new ArrayDeque<>();
                input = ConnectionEngine.EMPTY;
            }

            @Override
            public void offer(final byte[] plain) {
                inputQueue.add(plain);
            }

            @Override
            public boolean hasBufferedBytes() {
                return !inputQueue.isEmpty() || inputPos < input.length;
            }

            @Override
            public boolean hasPendingInput() {
                return hasBufferedBytes();
            }

            @Override
            public PreparationStage stageAfterSecurity() {
                return PreparationStage.HELLO;
            }

            @Override
            public boolean upgraded() {
                return true;
            }

            @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
            @PolicyException(
                    rule = "PMD.UncommentedEmptyMethodBody",
                    reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @Override
            public void release() {}

            @Override
            public void process() throws IOException {
                while (!transportGone && !abandoned && fillInput()) {
                    if (!acceptPlain()) {
                        break;
                    }
                }
            }

            private boolean fillInput() {
                boolean ready = inputPos < input.length;
                if (!ready) {
                    final byte[] next = inputQueue.poll();
                    if (next != null) {
                        input = next;
                        inputPos = 0;
                        ready = true;
                    }
                }
                return ready;
            }

            private boolean acceptPlain() throws IOException {
                final ReceiveProgress progress = coreEndpoint.receiveBounded(
                        input, inputPos, input.length - inputPos, MAX_STEP_UNITS, collectionSpace);
                collectEvents();
                final boolean keepGoing;
                if (closedSeen) {
                    inputPos = input.length;
                    inputQueue.clear();
                    keepGoing = false;
                } else {
                    inputPos += progress.consumed();
                    if (progress.collectionRequired()) {
                        final boolean progressed = writeOutputs();
                        collectEvents();
                        keepGoing = progressed;
                    } else {
                        keepGoing = progress.consumed() != 0;
                    }
                }
                return keepGoing;
            }
        }

        private final class MessageInbound implements Inbound {
            private final MessageWire messages;
            private final Queue<byte[]> inputQueue = new ArrayDeque<>();
            private Optional<WireMessage> pendingMessage = Optional.empty();

            private MessageInbound(final MessageWire messages) {
                this.messages = messages;
            }

            @Override
            public void offer(final byte[] plain) {
                inputQueue.add(plain);
            }

            @Override
            public boolean hasBufferedBytes() {
                return !inputQueue.isEmpty();
            }

            @Override
            public boolean hasPendingInput() {
                return !inputQueue.isEmpty() || pendingMessage.isPresent() || messages.hasMessages();
            }

            @Override
            public PreparationStage stageAfterSecurity() {
                return PreparationStage.UPGRADE;
            }

            @Override
            public boolean upgraded() {
                return messages.established();
            }

            @Override
            public void release() {
                messages.release();
            }

            @Override
            public void process() throws IOException {
                final MessagePump pump = new MessagePump(messages);
                boolean running = true;
                while (running && !transportGone && !abandoned) {
                    running = pump.drainOne();
                }
            }

            private final class MessagePump {
                private final MessageWire wire;

                private MessagePump(final MessageWire wire) {
                    this.wire = wire;
                }

                private boolean drainOne() throws IOException {
                    final WireMessage message = pendingMessage.isPresent() ? pendingMessage.get() : wire.pollMessage();
                    final boolean keepGoing;
                    if (message == null) {
                        keepGoing = feedChunk();
                    } else {
                        keepGoing = acceptMessage(message);
                    }
                    return keepGoing;
                }

                private boolean feedChunk() throws IOException {
                    final byte[] chunk = inputQueue.poll();
                    boolean keepGoing = chunk != null;
                    if (keepGoing) {
                        try {
                            wire.feed(chunk);
                            if (stage == PreparationStage.UPGRADE && wire.established()) {
                                stage = PreparationStage.HELLO;
                            }
                        } catch (WireUpgradeException e) {
                            failUpgrade(e);
                            keepGoing = false;
                        }
                    }
                    return keepGoing;
                }

                private void failUpgrade(final WireUpgradeException failure) {
                    transportFailed(new WebSocketUpgradeException(
                            String.valueOf(failure.getMessage()), failure.httpStatus(), failure));
                }

                private boolean acceptMessage(final WireMessage message) throws IOException {
                    pendingMessage = Optional.empty();
                    final boolean keepGoing;
                    if (message.kind() == WireMessage.Kind.PEER_CLOSED) {
                        failPeerClosed();
                        keepGoing = false;
                    } else if (closedSeen) {
                        keepGoing = true;
                    } else {
                        keepGoing = deliver(message);
                    }
                    return keepGoing;
                }

                private void failPeerClosed() {
                    transportFailed(new EOFException("상대가 WebSocket Close를 보냈다"));
                }

                private boolean deliver(final WireMessage message) throws IOException {
                    final ReceiveProgress progress = message.kind() == WireMessage.Kind.BINARY
                            ? coreEndpoint.receiveUnit(message.bytes(), 0, message.length(), collectionSpace)
                            : coreEndpoint.receiveUnsupportedInput(collectionSpace);
                    collectEvents();
                    boolean keepGoing = true;
                    if (progress.collectionRequired()) {
                        pendingMessage = Optional.of(message);
                        keepGoing = writeOutputs();
                        collectEvents();
                    }
                    return keepGoing;
                }
            }
        }

        private final class StreamOutbound implements Outbound {

            private Optional<EndpointOutput> writing = Optional.empty();
            private byte[] writingBytes;
            private int stepRemaining;

            @SuppressFBWarnings(
                    value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                    justification = "StreamOutbound.write runs only as part of the owning Netty EventLoop drive step.")
            @PolicyException(
                    rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                    reason = "StreamOutbound.write runs only as part of the owning Netty EventLoop drive step.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @PolicyException(
                    rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                    reason = "StreamOutbound.write runs only as part of the owning Netty EventLoop drive step.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            private int writingOffset;

            private Optional<ByteBuf> writingBuffer = Optional.empty();

            StreamOutbound() {
                writingBytes = ConnectionEngine.EMPTY;
            }

            @Override
            public boolean write() throws IOException {
                boolean progressed = false;
                boolean open = true;
                boolean result = true;
                while (open) {
                    final EndpointOutput output = coreEndpoint.nextOutput();
                    if (output == null) {
                        release();
                        returnAllHeldBytes();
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
                        final ByteBuf buffer = connectionParams.allocateDirectBuffer(writingBytes.length);
                        buffer.writeBytes(writingBytes);
                        writingBuffer = Optional.of(buffer);
                    }
                }
                stepRemaining = writingBytes.length - writingOffset;
                final int count = writeSome(stepRemaining);
                if (count > 0) {
                    coreEndpoint.outputProgress(output.id(), count);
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
                final int count = Objects.requireNonNull(channel.get()).writeAttempt(buffer.nioBuffer());
                buffer.skipBytes(count);
                return count;
            }

            @Override
            public boolean pending() {
                return writing.isPresent() || coreEndpoint.nextOutput() != null;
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
                    returnHeldBytes(released.get().applicationStreamId());
                }
                if (writingBuffer.isPresent()) {
                    final ByteBuf buffer = writingBuffer.get();
                    writingBuffer = Optional.empty();
                    buffer.release();
                }
            }
        }

        private final class MessageOutbound implements Outbound {
            private final MessageWire messages;
            private Optional<byte[]> pendingBytes = Optional.empty();

            private int pendingOffset;

            private MessageOutbound(final MessageWire messages) {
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
                        final EndpointOutput output = coreEndpoint.nextOutput();
                        if (output == null) {
                            returnAllHeldBytes();
                            result = true;
                            open = false;
                        } else {
                            final byte[] frame = output.readOnlyBytes();
                            messages.sendMessage(frame);
                            coreEndpoint.outputProgress(output.id(), frame.length);
                            returnHeldBytes(output.applicationStreamId());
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
                    count = Objects.requireNonNull(channel.get())
                            .writeAttempt(ByteBuffer.wrap(bytes, pendingOffset, remaining));
                }
                return count;
            }

            @Override
            public boolean pending() {
                return pendingBytes.isPresent()
                        || (messages.established() && coreEndpoint.nextOutput() != null)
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

            @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
            @PolicyException(
                    rule = "PMD.UncommentedEmptyMethodBody",
                    reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            @Override
            public void release() {}
        }
    }
}
