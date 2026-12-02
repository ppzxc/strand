package io.github.ppzxc.strand.netty;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Selects the transport used for a connection.
@NullMarked
public final class Transport {
    /// The default WebSocket path.
    public static final String DEFAULT_PATH = "/";

    private static final Transport TCP_TRANSPORT = new Transport(null);

    private final @Nullable String webSocketPath;

    private Transport(final @Nullable String path) {
        this.webSocketPath = path;
    }

    /// Selects the TCP transport.
    public static Transport tcp() {
        return TCP_TRANSPORT;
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
        rejectIllegalCharacters(path);
        return new Transport(path);
    }

    private static void rejectIllegalCharacters(final String path) {
        for (int i = 0; i < path.length(); i++) {
            final char character = path.charAt(i);
            if (character <= ' ' || character == 0x7f || character == '?' || character == '#' || character > 0x7e) {
                throw new IllegalArgumentException("WebSocket 경로에 쓸 수 없는 문자가 있다: " + path);
            }
        }
    }

    /// Returns whether this transport uses WebSocket.
    public boolean isWebSocket() {
        return webSocketPath != null;
    }

    /// Returns the WebSocket path, or null for TCP.
    public @Nullable String path() {
        return webSocketPath;
    }

    /// Compares transports by their WebSocket paths.
    @Override
    public boolean equals(final @Nullable Object other) {
        return other instanceof Transport && Objects.equals(webSocketPath, ((Transport) other).webSocketPath);
    }

    /// Returns a hash code consistent with equals.
    @Override
    public int hashCode() {
        return Objects.hashCode(webSocketPath);
    }

    /// Returns a description of this transport.
    @Override
    public String toString() {
        return webSocketPath == null ? "tcp" : "webSocket(" + webSocketPath + ")";
    }
}
