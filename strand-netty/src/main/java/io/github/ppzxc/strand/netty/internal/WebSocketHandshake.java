package io.github.ppzxc.strand.netty.internal;

import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import io.netty.handler.codec.http.websocketx.WebSocketHandshakeException;
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketVersion;
import io.netty.util.ReferenceCountUtil;
import java.net.URI;
import java.util.Objects;
import java.util.function.Supplier;

final class WebSocketHandshake {
    private static final int MAX_HTTP_BYTES = 16 * 1024;

    private WebSocketHandshake() {}

    static WebSocketWire server(final String path, final int maxMessageBytes) {
        final WebSocketWire[] self = new WebSocketWire[1];
        final EmbeddedChannel channel = new EmbeddedChannel(
                new HttpServerCodec(),
                new HttpObjectAggregator(MAX_HTTP_BYTES),
                new ServerUpgrade(() -> self[0], path, maxMessageBytes));
        self[0] = new WebSocketWire(false, maxMessageBytes, channel);
        return self[0];
    }

    static WebSocketWire client(final URI uri, final int maxMessageBytes, final HttpHeaders headers) {
        final WebSocketWire[] self = new WebSocketWire[1];
        final WebSocketClientHandshaker handshaker = WebSocketClientHandshakerFactory.newHandshaker(
                uri,
                WebSocketVersion.V13,
                WebSocketWire.SUBPROTOCOL,
                false,
                namedAuthority(uri).add(headers),
                maxMessageBytes);
        final EmbeddedChannel channel = new EmbeddedChannel(
                new HttpClientCodec(),
                new RejectedUpgrade(() -> self[0]),
                new HttpObjectAggregator(MAX_HTTP_BYTES),
                new ClientUpgrade(() -> self[0], handshaker));
        self[0] = new WebSocketWire(true, maxMessageBytes, channel);
        self[0].useClientHandshaker(handshaker);
        return self[0];
    }

    private static HttpHeaders namedAuthority(final URI uri) {
        final HttpHeaders headers = new DefaultHttpHeaders();
        if (uri.getHost() == null) {
            final String authority = uri.getRawAuthority();
            headers.set(HttpHeaderNames.HOST, authority);
            headers.set(HttpHeaderNames.ORIGIN, uri.getScheme().replace("ws", "http") + "://" + authority);
        }
        return headers;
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
            } else {
                handlePath(ctx, self, request);
            }
        }

        private void handlePath(
                final ChannelHandlerContext ctx, final WebSocketWire self, final FullHttpRequest request) {
            if (path.equals(new QueryStringDecoder(request.uri()).rawPath())) {
                handleUpgrade(ctx, self, request);
            } else {
                reject(ctx, self, HttpResponseStatus.NOT_FOUND, "경로가 다르다: " + request.uri());
            }
        }

        private void handleUpgrade(
                final ChannelHandlerContext ctx, final WebSocketWire self, final FullHttpRequest request) {
            if (isUpgrade(request)) {
                requireKeyAndVersion(ctx, self, request);
            } else {
                reject(ctx, self, HttpResponseStatus.NOT_FOUND, "WebSocket 업그레이드 요청이 아니다");
            }
        }

        private void requireKeyAndVersion(
                final ChannelHandlerContext ctx, final WebSocketWire self, final FullHttpRequest request) {
            if (request.headers().contains(HttpHeaderNames.SEC_WEBSOCKET_KEY)
                    && request.headers().contains(HttpHeaderNames.SEC_WEBSOCKET_VERSION)) {
                chooseProtocol(ctx, self, request);
            } else {
                reject(
                        ctx,
                        self,
                        HttpResponseStatus.BAD_REQUEST,
                        "Sec-WebSocket-Key나 Sec-WebSocket-Version이 없는 업그레이드 요청");
            }
        }

        private void chooseProtocol(
                final ChannelHandlerContext ctx, final WebSocketWire self, final FullHttpRequest request) {
            if (offersStrand(request)) {
                request.headers().set(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL, WebSocketWire.SUBPROTOCOL);
                upgrade(ctx, self, request);
            } else {
                reject(
                        ctx,
                        self,
                        HttpResponseStatus.BAD_REQUEST,
                        "하위 프로토콜 " + WebSocketWire.SUBPROTOCOL + "이(가) 제시되지 않았다");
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
                    if (Objects.equals(header.substring(from, tokenEnd).trim(), WebSocketWire.SUBPROTOCOL)) {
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

        @SuppressWarnings({"FutureReturnValueIgnored", "PMD.AvoidCatchingGenericException"})
        private void upgrade(final ChannelHandlerContext ctx, final WebSocketWire self, final FullHttpRequest request) {
            final String host = request.headers().get(HttpHeaderNames.HOST, "localhost");
            final WebSocketServerHandshaker handshaker = new WebSocketServerHandshakerFactory(
                            "ws://" + host + path, WebSocketWire.SUBPROTOCOL, false, maxMessageBytes)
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
                    if (Objects.equals(handshaker.actualSubprotocol(), WebSocketWire.SUBPROTOCOL)) {
                        ctx.pipeline().addLast(new WebSocketFrameAggregator(self.maxMessageBytes));
                        ctx.pipeline().remove(this);
                        self.upgraded();
                    } else {
                        self.failUpgrade(new WireUpgradeException(
                                "서버가 하위 프로토콜 " + WebSocketWire.SUBPROTOCOL + "을(를) 선택하지 않았다",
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
