package io.github.ppzxc.strand.netty.internal;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public final class WireFactory {
    private static final String[] REQUIRED = {
        "io.netty.handler.codec.http.HttpServerCodec",
        "io.netty.handler.codec.http.websocketx.WebSocketFrame",
        "io.netty.handler.codec.http.websocketx.WebSocketServerHandshaker"
    };

    private WireFactory() {}

    public static void requireCodec() {
        final ClassLoader context = contextClassLoader();
        requireCodec(context == null ? ClassLoader.getSystemClassLoader() : context);
    }

    static void requireCodec(final ClassLoader loader) {
        for (final String name : REQUIRED) {
            try {
                Class.forName(name, false, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                throw new IllegalStateException(
                        "WebSocket 전송에는 netty-codec-http가 필요하다(클래스패스에 " + name
                                + "이(가) 없다). 앱이 netty-codec-http를 Netty와 같은 버전으로 제공해야 한다",
                        e);
            }
        }
    }

    private static @Nullable ClassLoader contextClassLoader() {
        return Thread.currentThread().getContextClassLoader();
    }

    public static MessageWire server(final String path, final int maxMessageBytes) {
        return WebSocketWire.server(path, maxMessageBytes);
    }

    public static MessageWire client(
            final URI uri, final int maxMessageBytes, final List<Map.Entry<String, String>> headers) {
        return WebSocketWire.client(uri, maxMessageBytes, headers);
    }
}
