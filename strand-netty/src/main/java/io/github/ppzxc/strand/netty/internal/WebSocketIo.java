package io.github.ppzxc.strand.netty.internal;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocket13FrameEncoder;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.util.ReferenceCountUtil;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.Queue;
import org.jspecify.annotations.Nullable;

abstract class WebSocketIo implements MessageWire {
    final int maxMessageBytes;
    final EmbeddedChannel handshake;
    final EmbeddedChannel encoder;
    final Queue<WireMessage> messages = new ArrayDeque<>();

    @Nullable
    WebSocketClientHandshaker clientHandshaker;

    @Nullable
    WireUpgradeException upgradeFailure;

    boolean upgradeComplete;
    boolean broken;
    boolean closeFrameSent;
    boolean handshakePending;
    boolean released;
    Optional<byte[]> pendingPong = Optional.empty();
    private final Frames frames;

    WebSocketIo(final boolean client, final int maxMessageBytes, final EmbeddedChannel handshake) {
        this.maxMessageBytes = maxMessageBytes;
        this.handshake = handshake;
        this.encoder = new EmbeddedChannel(new WebSocket13FrameEncoder(client));
        this.frames = new Frames();
    }

    @Override
    public boolean established() {
        return upgradeComplete;
    }

    void failUpgrade(final WireUpgradeException failure) {
        this.upgradeFailure = failure;
    }

    @Override
    @SuppressWarnings({"FutureReturnValueIgnored", "PMD.AvoidCatchingGenericException"})
    public void start() throws IOException {
        final WebSocketClientHandshaker handshaker = clientHandshaker;
        if (handshaker == null) {
            return;
        }
        try {
            handshaker.handshake(handshake);
        } catch (RuntimeException e) {
            throw new WireUpgradeException("업그레이드 요청을 만들지 못했다", 0, e);
        }
    }

    @Override
    public void feed(final byte[] bytes) throws IOException {
        if (broken || released) {
            return;
        }
        final boolean wasEstablished = upgradeComplete;
        acceptInbound(bytes);
        afterFeed(wasEstablished);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void acceptInbound(final byte[] bytes) {
        try {
            handshake.writeInbound(Unpooled.wrappedBuffer(bytes));
        } catch (RuntimeException e) {
            if (!upgradeComplete && upgradeFailure == null) {
                upgradeFailure = new WireUpgradeException("업그레이드 중 입력을 해석하지 못했다", 0, e);
            } else if (upgradeComplete) {
                frames.rejectAfterDecoded();
            }
        }
    }

    private void afterFeed(final boolean wasEstablished) throws IOException {
        if (upgradeFailure != null) {
            broken = true;
            throw upgradeFailure;
        }
        if (upgradeComplete) {
            frames.collect();
        } else if (!wasEstablished && !handshake.isOpen()) {
            broken = true;
            throw new WireUpgradeException("업그레이드를 마치기 전에 통로가 닫혔다", 0);
        }
    }

    @Override
    public boolean hasMessages() {
        return !messages.isEmpty();
    }

    @Override
    public @Nullable WireMessage pollMessage() {
        return messages.poll();
    }

    @Override
    public byte[] pollWire() {
        byte[] bytes = new byte[0];
        if (wirePending()) {
            final ByteBuf out = Unpooled.buffer();
            try {
                frames.drain(handshake, out, !upgradeComplete || handshakePending);
                handshakePending = false;
                frames.writePendingPong();
                frames.drain(encoder, out, true);
                if (out.isReadable()) {
                    bytes = ByteBufUtil.getBytes(out);
                }
            } finally {
                out.release();
            }
        }
        return bytes;
    }

    @Override
    public void sendClose(final int status) {
        if (!upgradeComplete || closeFrameSent || released) {
            return;
        }
        frames.writePendingPong();
        closeFrameSent = true;
        encoder.writeOutbound(status < 0 ? new CloseWebSocketFrame() : new CloseWebSocketFrame(status, ""));
    }

    private final class Frames {
        private final EmbeddedChannel inbound;

        private Frames() {
            this.inbound = handshake;
        }

        private void drain(final EmbeddedChannel channel, final ByteBuf into, final boolean keep) {
            Object next = channel.readOutbound();
            while (next != null) {
                if (next instanceof ByteBuf) {
                    final ByteBuf buffer = (ByteBuf) next;
                    if (keep) {
                        into.writeBytes(buffer);
                    }
                    buffer.release();
                } else {
                    ReferenceCountUtil.release(next);
                }
                next = channel.readOutbound();
            }
        }

        private void collect() {
            boolean more = !broken;
            while (more) {
                final Object next = inbound.readInbound();
                if (next != null) {
                    try {
                        takeFrame(next);
                    } finally {
                        ReferenceCountUtil.release(next);
                    }
                }
                more = next != null && !broken;
            }
        }

        private void rejectAfterDecoded() {
            collect();
            if (!broken) {
                broken = true;
                messages.add(WireMessage.unsupported());
            }
        }

        private void takeFrame(final Object next) {
            if (next instanceof BinaryWebSocketFrame) {
                messages.add(WireMessage.binaryOwned(ByteBufUtil.getBytes(((BinaryWebSocketFrame) next).content())));
            } else if (next instanceof PingWebSocketFrame) {
                pong((PingWebSocketFrame) next);
            } else if (next instanceof CloseWebSocketFrame) {
                final CloseWebSocketFrame close = (CloseWebSocketFrame) next;
                sendClose(close.statusCode());
                messages.add(WireMessage.peerClosed());
                broken = true;
            } else if (!(next instanceof PongWebSocketFrame)) {
                messages.add(WireMessage.unsupported());
                broken = true;
            }
        }

        private void pong(final PingWebSocketFrame ping) {
            if (!closeFrameSent) {
                pendingPong = Optional.of(ByteBufUtil.getBytes(ping.content()));
            }
        }

        private void writePendingPong() {
            if (pendingPong.isPresent()) {
                encoder.writeOutbound(new PongWebSocketFrame(Unpooled.wrappedBuffer(pendingPong.get())));
                pendingPong = Optional.empty();
            }
        }
    }
}
