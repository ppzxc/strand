package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocket13FrameDecoder;
import io.netty.handler.codec.http.websocketx.WebSocket13FrameEncoder;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketDecoderConfig;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import io.netty.handler.codec.http.websocketx.WebSocketHandshakeException;
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketVersion;
import io.netty.util.ReferenceCountUtil;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.function.Supplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Encodes and decodes WebSocket transport messages.
@NullMarked
public final class WebSocketWire implements MessageWire {
    public static final String SUBPROTOCOL = "strand";

    private static final byte[] EMPTY = new byte[0];

    private static final int MAX_HTTP_BYTES = 16 * 1024;

    private final int maxMessageBytes;
    private final EmbeddedChannel handshake;
    private final EmbeddedChannel encoder;
    private final Queue<WireMessage> messages = new ArrayDeque<>();
    private @Nullable WebSocketClientHandshaker clientHandshaker;
    private @Nullable WireUpgradeException upgradeFailure;
    private boolean upgradeComplete;
    private boolean broken;
    private boolean closeFrameSent;
    private boolean handshakePending;
    private boolean released;

    private WebSocketWire(final boolean client, final int maxMessageBytes, final EmbeddedChannel handshake) {
        this.maxMessageBytes = maxMessageBytes;
        this.handshake = handshake;
        this.encoder = new EmbeddedChannel(new WebSocket13FrameEncoder(client));
    }

    public static WebSocketWire server(final String path, final int maxMessageBytes) {
        final WebSocketWire[] self = new WebSocketWire[1];
        final EmbeddedChannel channel = new EmbeddedChannel(
                new HttpServerCodec(),
                new HttpObjectAggregator(MAX_HTTP_BYTES),
                new ServerUpgrade(() -> self[0], path, maxMessageBytes));
        self[0] = new WebSocketWire(false, maxMessageBytes, channel);
        return self[0];
    }

    public static WebSocketWire client(final URI uri, final int maxMessageBytes) {
        final WebSocketWire[] self = new WebSocketWire[1];
        final WebSocketClientHandshaker handshaker = WebSocketClientHandshakerFactory.newHandshaker(
                uri, WebSocketVersion.V13, SUBPROTOCOL, false, null, maxMessageBytes);
        final EmbeddedChannel channel = new EmbeddedChannel(
                new HttpClientCodec(),
                new HttpObjectAggregator(MAX_HTTP_BYTES),
                new ClientUpgrade(() -> self[0], handshaker));
        self[0] = new WebSocketWire(true, maxMessageBytes, channel);
        self[0].clientHandshaker = handshaker;
        return self[0];
    }

    public static WebSocketWire established(final boolean client, final int maxMessageBytes) {
        final EmbeddedChannel channel = new EmbeddedChannel(
                frameDecoder(client, maxMessageBytes), new WebSocketFrameAggregator(maxMessageBytes));
        final WebSocketWire wire = new WebSocketWire(client, maxMessageBytes, channel);
        wire.upgradeComplete = true;
        return wire;
    }

    @Override
    public boolean established() {
        return upgradeComplete;
    }

    private void failUpgrade(final WireUpgradeException failure) {
        this.upgradeFailure = failure;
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
    @SuppressWarnings("FutureReturnValueIgnored")
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason =
                    "The client handshaker's future is completed through inbound handshake events handled by this wire.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
        try {
            handshake.writeInbound(Unpooled.wrappedBuffer(bytes));
        } catch (RuntimeException e) {
            if (!upgradeComplete && upgradeFailure == null) {
                upgradeFailure = new WireUpgradeException("업그레이드 중 입력을 해석하지 못했다", 0, e);
            } else if (upgradeComplete) {
                broken = true;
                messages.add(WireMessage.unsupported());
            }
        }
        if (upgradeFailure != null) {
            broken = true;
            throw upgradeFailure;
        }
        if (upgradeComplete) {
            collectFrames();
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
        byte[] bytes = EMPTY;
        if (wirePending()) {
            final ByteBuf out = Unpooled.buffer();
            try {
                drain(handshake, out, !upgradeComplete || handshakePending);
                handshakePending = false;
                drain(encoder, out, true);
                if (out.isReadable()) {
                    bytes = ByteBufUtil.getBytes(out);
                }
            } finally {
                out.release();
            }
        }
        return bytes;
    }

    private static void drain(final EmbeddedChannel channel, final ByteBuf into, final boolean keep) {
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

    @Override
    public boolean wirePending() {
        final boolean handshakeBytes =
                !handshake.outboundMessages().isEmpty() && (!upgradeComplete || handshakePending);
        return handshakeBytes || !encoder.outboundMessages().isEmpty();
    }

    @Override
    public void sendMessage(final byte[] bytes) throws IOException {
        if (!upgradeComplete || closeFrameSent || released) {
            throw new IOException("메시지를 보낼 수 없다");
        }
        encoder.writeOutbound(new BinaryWebSocketFrame(Unpooled.wrappedBuffer(bytes)));
    }

    @Override
    public void sendClose(final int status) {
        if (!upgradeComplete || closeFrameSent || released) {
            return;
        }
        closeFrameSent = true;
        encoder.writeOutbound(status < 0 ? new CloseWebSocketFrame() : new CloseWebSocketFrame(status, ""));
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
        handshake.finishAndReleaseAll();
        encoder.finishAndReleaseAll();
    }

    private void collectFrames() {
        Object next = handshake.readInbound();
        while (next != null) {
            try {
                if (next instanceof BinaryWebSocketFrame) {
                    messages.add(
                            WireMessage.binaryOwned(ByteBufUtil.getBytes(((BinaryWebSocketFrame) next).content())));
                } else if (next instanceof PingWebSocketFrame) {
                    if (!closeFrameSent) {
                        encoder.writeOutbound(new PongWebSocketFrame(
                                ((PingWebSocketFrame) next).content().retainedSlice()));
                    }
                } else if (next instanceof CloseWebSocketFrame) {
                    final CloseWebSocketFrame close = (CloseWebSocketFrame) next;
                    sendClose(close.statusCode());
                    messages.add(WireMessage.peerClosed());
                    broken = true;
                } else if (!(next instanceof PongWebSocketFrame)) {
                    messages.add(WireMessage.unsupported());
                    broken = true;
                }
            } finally {
                ReferenceCountUtil.release(next);
            }
            if (broken) {
                break;
            }
            next = handshake.readInbound();
        }
    }

    private void upgraded() {
        upgradeComplete = true;
        handshakePending = true;
    }

    private static final class ServerUpgrade extends ChannelInboundHandlerAdapter {
        private final Supplier<WebSocketWire> wire;
        private final String path;
        private final int maxMessageBytes;

        ServerUpgrade(final Supplier<WebSocketWire> wire, final String path, final int maxMessageBytes) {
            super();
            this.wire = wire;
            this.path = path;
            this.maxMessageBytes = maxMessageBytes;
        }

        @Override
        public void channelRead(final ChannelHandlerContext ctx, final Object message) {
            if (!(message instanceof FullHttpRequest)) {
                ReferenceCountUtil.release(message);
                return;
            }
            final FullHttpRequest request = (FullHttpRequest) message;
            try {
                handle(ctx, request);
            } finally {
                request.release();
            }
        }

        private void handle(final ChannelHandlerContext ctx, final FullHttpRequest request) {
            final WebSocketWire self = wire.get();
            if (request.decoderResult().isFailure()) {
                reject(ctx, self, HttpResponseStatus.BAD_REQUEST, "형식이 어긋난 HTTP 요청");
            } else if (path.equals(new QueryStringDecoder(request.uri()).rawPath())) {
                if (isUpgrade(request)) {
                    if (offersStrand(request)) {
                        upgrade(ctx, self, request);
                    } else {
                        reject(ctx, self, HttpResponseStatus.BAD_REQUEST, "하위 프로토콜 " + SUBPROTOCOL + "이(가) 제시되지 않았다");
                    }
                } else {
                    reject(ctx, self, HttpResponseStatus.NOT_FOUND, "WebSocket 업그레이드 요청이 아니다");
                }
            } else {
                reject(ctx, self, HttpResponseStatus.NOT_FOUND, "경로가 다르다: " + request.uri());
            }
        }

        private static boolean isUpgrade(final FullHttpRequest request) {
            return Objects.equals(request.method(), HttpMethod.GET)
                    && request.headers().containsValue(HttpHeaderNames.CONNECTION, HttpHeaderValues.UPGRADE, true)
                    && request.headers().containsValue(HttpHeaderNames.UPGRADE, HttpHeaderValues.WEBSOCKET, true);
        }

        private static boolean offersStrand(final FullHttpRequest request) {
            boolean offered = false;
            for (final String header : request.headers().getAll(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL)) {
                int from = 0;
                while (!offered && from <= header.length()) {
                    final int comma = header.indexOf(',', from);
                    final int tokenEnd = comma < 0 ? header.length() : comma;
                    if (Objects.equals(header.substring(from, tokenEnd).trim(), SUBPROTOCOL)) {
                        offered = true;
                    } else {
                        from = tokenEnd + 1;
                    }
                }
                if (offered) {
                    break;
                }
            }
            return offered;
        }

        @SuppressWarnings("FutureReturnValueIgnored")
        private void upgrade(final ChannelHandlerContext ctx, final WebSocketWire self, final FullHttpRequest request) {
            final String host = request.headers().get(HttpHeaderNames.HOST, "localhost");
            final WebSocketServerHandshaker handshaker = new WebSocketServerHandshakerFactory(
                            "ws://" + host + path, SUBPROTOCOL, false, maxMessageBytes)
                    .newHandshaker(request);
            boolean upgraded = false;
            if (handshaker == null) {
                WebSocketServerHandshakerFactory.sendUnsupportedVersionResponse(ctx.channel());
                self.failUpgrade(new WireUpgradeException("지원하지 않는 WebSocket 버전", 426));
            } else {
                try {
                    handshaker.handshake(ctx.channel(), request);
                    upgraded = true;
                } catch (RuntimeException e) {
                    self.failUpgrade(new WireUpgradeException("업그레이드를 마치지 못했다", 0, e));
                }
            }
            if (upgraded) {
                ctx.pipeline().addLast(new WebSocketFrameAggregator(maxMessageBytes));
                ctx.pipeline().remove(this);
                self.upgraded();
            }
        }

        @SuppressWarnings("FutureReturnValueIgnored")
        private static void reject(
                final ChannelHandlerContext ctx,
                final WebSocketWire self,
                final HttpResponseStatus status,
                final String reason) {
            final FullHttpResponse response =
                    new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.EMPTY_BUFFER);
            response.headers()
                    .set(HttpHeaderNames.CONTENT_LENGTH, 0)
                    .set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            ctx.writeAndFlush(response);
            self.failUpgrade(new WireUpgradeException(reason, status.code()));
        }
    }

    private static final class ClientUpgrade extends ChannelInboundHandlerAdapter {
        private final Supplier<WebSocketWire> wire;
        private final WebSocketClientHandshaker handshaker;

        ClientUpgrade(final Supplier<WebSocketWire> wire, final WebSocketClientHandshaker handshaker) {
            super();
            this.wire = wire;
            this.handshaker = handshaker;
        }

        @Override
        public void channelRead(final ChannelHandlerContext ctx, final Object message) {
            if (message instanceof FullHttpResponse) {
                final FullHttpResponse response = (FullHttpResponse) message;
                final WebSocketWire self = wire.get();
                try {
                    handshaker.finishHandshake(ctx.channel(), response);
                    if (Objects.equals(handshaker.actualSubprotocol(), SUBPROTOCOL)) {
                        ctx.pipeline().addLast(new WebSocketFrameAggregator(self.maxMessageBytes));
                        ctx.pipeline().remove(this);
                        self.upgraded();
                    } else {
                        self.failUpgrade(new WireUpgradeException(
                                "서버가 하위 프로토콜 " + SUBPROTOCOL + "을(를) 선택하지 않았다",
                                response.status().code()));
                    }
                } catch (WebSocketHandshakeException | IllegalStateException e) {
                    self.failUpgrade(new WireUpgradeException(
                            "업그레이드 응답이 거절됐다: " + response.status(),
                            response.status().code(),
                            e));
                } finally {
                    response.release();
                }
            } else {
                ReferenceCountUtil.release(message);
            }
        }
    }
}
