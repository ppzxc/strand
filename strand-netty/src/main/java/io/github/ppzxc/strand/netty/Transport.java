package io.github.ppzxc.strand.netty;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Selects the transport used for a connection.
@NullMarked
public final class Transport {
    /// The default WebSocket path.
    public static final String DEFAULT_PATH = "/";

    private static final Transport TCP = new Transport(null);

    private final @Nullable String path;

    private Transport(final @Nullable String path) {
        this.path = path;
    }

    /// Selects the TCP transport.
    public static Transport tcp() {
        return TCP;
    }

    /// Selects the WebSocket transport with the default path.
    public static Transport webSocket() {
        return webSocket(DEFAULT_PATH);
    }

    /// Selects the WebSocket transport with the supplied path.
    public static Transport webSocket(final String path) {
        Objects.requireNonNull(path, "path");
        if (path.isEmpty() || path.charAt(0) != '/') {
            throw new IllegalArgumentException("WebSocket 경로는 /로 시작해야 한다: " + path);
        }
        for (int i = 0; i < path.length(); i++) {
            final char c = path.charAt(i);
            if (c <= ' ' || c == 0x7f || c == '?' || c == '#' || c > 0x7e) {
                throw new IllegalArgumentException("WebSocket 경로에 쓸 수 없는 문자가 있다: " + path);
            }
        }
        return new Transport(path);
    }

    /// Returns whether this transport uses WebSocket.
    public boolean isWebSocket() {
        return path != null;
    }

    /// Returns the WebSocket path, or null for TCP.
    public @Nullable String path() {
        return path;
    }

    /// Compares transports by their WebSocket paths.
    @Override
    public boolean equals(final @Nullable Object other) {
        return other instanceof Transport && Objects.equals(path, ((Transport) other).path);
    }

    /// Returns a hash code consistent with equals.
    @Override
    public int hashCode() {
        return Objects.hashCode(path);
    }

    /// Returns a description of this transport.
    @Override
    public String toString() {
        return path == null ? "tcp" : "webSocket(" + path + ")";
    }
}
