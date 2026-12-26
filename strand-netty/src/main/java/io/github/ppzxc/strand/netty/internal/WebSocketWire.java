package io.github.ppzxc.strand.netty.internal;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocket13FrameDecoder;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketDecoderConfig;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class WebSocketWire extends WebSocketIo {
    public static final String SUBPROTOCOL = "strand";

    WebSocketWire(final boolean client, final int maxMessageBytes, final EmbeddedChannel handshake) {
        super(client, maxMessageBytes, handshake);
    }

    public static WebSocketWire server(final String path, final int maxMessageBytes) {
        return WebSocketHandshake.server(path, maxMessageBytes);
    }

    public static WebSocketWire client(
            final URI uri, final int maxMessageBytes, final List<Map.Entry<String, String>> headers) {
        final HttpHeaders added = new DefaultHttpHeaders();
        headers.forEach(header -> added.add(header.getKey(), header.getValue()));
        return WebSocketHandshake.client(uri, maxMessageBytes, added);
    }

    public static WebSocketWire established(final boolean client, final int maxMessageBytes) {
        final EmbeddedChannel channel = new EmbeddedChannel(
                frameDecoder(client, maxMessageBytes), new WebSocketFrameAggregator(maxMessageBytes));
        final WebSocketWire wire = new WebSocketWire(client, maxMessageBytes, channel);
        wire.upgradeComplete = true;
        return wire;
    }

    private static WebSocket13FrameDecoder frameDecoder(final boolean client, final int maxMessageBytes) {
        return new WebSocket13FrameDecoder(WebSocketDecoderConfig.newBuilder()
                .expectMaskedFrames(!client)
                .allowMaskMismatch(false)
                .allowExtensions(false)
                .maxFramePayloadLength(maxMessageBytes)
                .closeOnProtocolViolation(false)
                .build());
    }

    @Override
    public boolean isInputEnded() {
        return broken;
    }

    @Override
    public boolean wirePending() {
        final boolean handshakeBytes =
                !handshake.outboundMessages().isEmpty() && (!upgradeComplete || handshakePending);
        return handshakeBytes
                || pendingPong.isPresent()
                || !encoder.outboundMessages().isEmpty();
    }

    @Override
    public void sendMessage(final byte[] bytes) throws IOException {
        if (!upgradeComplete || closeFrameSent || released) {
            throw new IOException("메시지를 보낼 수 없다");
        }
        encoder.writeOutbound(new BinaryWebSocketFrame(Unpooled.wrappedBuffer(bytes)));
    }

    @Override
    public boolean closeSent() {
        return closeFrameSent;
    }

    @Override
    public void release() {
        if (released) {
            return;
        }
        released = true;
        messages.clear();
        pendingPong = Optional.empty();
        handshake.finishAndReleaseAll();
        encoder.finishAndReleaseAll();
    }

    void useClientHandshaker(final WebSocketClientHandshaker handshaker) {
        clientHandshaker = handshaker;
    }

    void upgraded() {
        upgradeComplete = true;
        handshakePending = true;
    }
}
