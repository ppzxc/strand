package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.ReceiveProgress;
import io.github.ppzxc.strand.netty.internal.MessageWire;
import io.github.ppzxc.strand.netty.internal.WireMessage;
import io.github.ppzxc.strand.netty.internal.WireUpgradeException;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.Queue;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class MessageInbound implements Inbound {
    private final ConnectionLoop loop;
    private final EngineState state;
    private final Endpoint endpoint;
    private final Outbound outbound;
    private final CollectionSpace collectionSpace;
    private final MessageWire messages;
    private final Queue<byte[]> inputQueue = new ArrayDeque<>();
    private Optional<WireMessage> pendingMessage = Optional.empty();

    MessageInbound(
            final ConnectionLoop loop,
            final EngineState state,
            final Endpoint endpoint,
            final Outbound outbound,
            final CollectionSpace collectionSpace,
            final MessageWire messages) {
        this.loop = loop;
        this.state = state;
        this.endpoint = endpoint;
        this.outbound = outbound;
        this.collectionSpace = collectionSpace;
        this.messages = messages;
    }

    @Override
    public void offer(final byte[] plain) {
        inputQueue.add(plain);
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
    public void process(final boolean inputEnded) throws IOException {
        final MessagePump pump = new MessagePump(messages, inputEnded);
        boolean running = true;
        while (running && !loop.isTransportGone() && !loop.isAbandoned()) {
            running = pump.drainOne();
        }
    }

    private final class MessagePump {
        private final MessageWire wire;
        private final boolean transportEnded;

        private MessagePump(final MessageWire wire, final boolean transportEnded) {
            this.wire = wire;
            this.transportEnded = transportEnded;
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
                    if (state.isAtStage(PreparationStage.UPGRADE) && wire.established()) {
                        state.setStage(PreparationStage.HELLO);
                    }
                } catch (WireUpgradeException e) {
                    failUpgrade(e);
                    keepGoing = false;
                }
            }
            return keepGoing;
        }

        private void failUpgrade(final WireUpgradeException failure) {
            loop.transportFailed(
                    new WebSocketUpgradeException(String.valueOf(failure.getMessage()), failure.httpStatus(), failure));
        }

        private boolean acceptMessage(final WireMessage message) throws IOException {
            pendingMessage = Optional.empty();
            final boolean keepGoing;
            if (message.kind() == WireMessage.Kind.PEER_CLOSED) {
                failPeerClosed();
                keepGoing = false;
            } else if (loop.isClosedSeen()) {
                keepGoing = true;
            } else {
                keepGoing = deliver(message);
            }
            return keepGoing;
        }

        private void failPeerClosed() {
            loop.transportFailed(new EOFException("상대가 WebSocket Close를 보냈다"));
        }

        private boolean deliver(final WireMessage message) throws IOException {
            final CollectionSpace space =
                    transportEnded || wire.isInputEnded() ? EngineState.UNLIMITED_SPACE : collectionSpace;
            final ReceiveProgress progress = message.kind() == WireMessage.Kind.BINARY
                    ? endpoint.receiveUnit(message.bytes(), 0, message.length(), space)
                    : endpoint.receiveUnsupportedInput(space);
            loop.collectEvents();
            boolean keepGoing = true;
            if (progress.collectionRequired()) {
                pendingMessage = Optional.of(message);
                keepGoing = outbound.write();
                loop.collectEvents();
            }
            return keepGoing;
        }
    }
}
