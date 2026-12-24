package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.OwnedResource;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

final class WsPeerSupport {
    private WsPeerSupport() {}

    static WsPeer connect(final int port, final String path, final EndpointConfig config, final boolean sendPreface)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (OwnedResource<Socket> owner = OwnedResource.own(new Socket(InetAddress.getLoopbackAddress(), port))) {
            final Socket socket = owner.resource();
            socket.setTcpNoDelay(true);
            final String key = RawWebSocketHandshake.newKey();
            socket.getOutputStream()
                    .write(RawWebSocketHandshake.upgradeRequest(path, "localhost:" + port, key, "strand")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            final InputStream input = socket.getInputStream();
            final String response = RawWebSocketHandshake.readHeaders(input);
            if (!response.startsWith("HTTP/1.1 101")
                    || !RawWebSocketHandshake.acceptFor(key)
                            .equals(RawWebSocketHandshake.header(response, "sec-websocket-accept"))
                    || !Objects.equals(RawWebSocketHandshake.header(response, "sec-websocket-protocol"), "strand")) {
                throw new AssertionError("업그레이드가 기대와 다르다:\n" + response);
            }
            final WsPeer peer = new WsPeer(socket, input, config, sendPreface);
            owner.transfer();
            return peer;
        }
    }

    static WsPeer connect(final int port, final String path)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return connect(port, path, EndpointConfig.defaults().maxConcurrentStreams(8), true);
    }

    static void await(final BooleanSupplier condition)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("기다리던 조건이 15초 안에 이뤄지지 않았다");
            }
            Thread.sleep(5);
        }
    }

    static void sendPing(final WsPeer peer, final byte[] payload) throws IOException {
        peer.sendRaw(RawWebSocket.encode(RawWebSocket.PING, true, payload, true));
    }

    static void sendBinary(final WsPeer peer, final byte[] payload) throws IOException {
        peer.sendRaw(RawWebSocket.encode(RawWebSocket.BINARY, true, payload, true));
    }

    static void sendText(final WsPeer peer, final String text) throws IOException {
        peer.sendRaw(RawWebSocket.encode(RawWebSocket.TEXT, true, text.getBytes(StandardCharsets.UTF_8), true));
    }

    static void sendClose(final WsPeer peer, final int status) throws IOException {
        peer.sendRaw(RawWebSocket.encode(RawWebSocket.CLOSE, true, RawWebSocket.closePayload(status), true));
    }

    static void sendFragmented(final WsPeer peer, final byte[] payload, final int parts) throws IOException {
        final int size = (payload.length + parts - 1) / parts;
        for (int i = 0; i < parts; i++) {
            final int from = i * size;
            final int end = Math.min(payload.length, from + size);
            final byte[] piece = Arrays.copyOfRange(payload, from, end);
            final boolean last = i == parts - 1;
            peer.sendRaw(
                    RawWebSocket.encode(i == 0 ? RawWebSocket.BINARY : RawWebSocket.CONTINUATION, last, piece, true));
        }
    }
}
