package io.github.ppzxc.strand.netty;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

public final class Transport {
    public static final String DEFAULT_PATH = "/";

    private static final Transport TCP_TRANSPORT = new Transport(null, Collections.emptyList());

    private static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    private static final Pattern HEADER_VALUE = Pattern.compile("(?:[!-~](?:[ -~]*[!-~])?)?");

    private static final Pattern HANDSHAKE_HEADER = Pattern.compile(
            "Host|Upgrade|Connection|Origin|Content-Length|Transfer-Encoding|Sec-WebSocket-.*",
            Pattern.CASE_INSENSITIVE);

    private final @Nullable String webSocketPath;
    private final List<Map.Entry<String, String>> upgradeHeaders;

    private Transport(final @Nullable String path, final List<Map.Entry<String, String>> headers) {
        this.webSocketPath = path;
        this.upgradeHeaders = headers;
    }

    public static Transport tcp() {
        return TCP_TRANSPORT;
    }

    public static Transport webSocket() {
        return webSocket(DEFAULT_PATH);
    }

    public static Transport webSocket(final String path) {
        Objects.requireNonNull(path, "path");
        if (path.isEmpty() || path.charAt(0) != '/') {
            throw new IllegalArgumentException("WebSocket 경로는 /로 시작해야 한다: " + path);
        }
        rejectIllegalCharacters(path);
        return new Transport(path, Collections.emptyList());
    }

    private static void rejectIllegalCharacters(final String path) {
        for (int i = 0; i < path.length(); i++) {
            final char character = path.charAt(i);
            if (character <= ' ' || character == 0x7f || character == '?' || character == '#' || character > 0x7e) {
                throw new IllegalArgumentException("WebSocket 경로에 쓸 수 없는 문자가 있다: " + path);
            }
        }
    }

    public Transport header(final String name, final String value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        if (!isWebSocket()) {
            throw new IllegalArgumentException("헤더는 WebSocket 전송에만 더할 수 있다");
        }
        if (!HEADER_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("헤더 이름이 RFC 9110 토큰이 아니다");
        }
        if (HANDSHAKE_HEADER.matcher(name).matches()) {
            throw new IllegalArgumentException("WebSocket 핸드셰이크가 정하는 헤더는 더할 수 없다: " + name);
        }
        if (!HEADER_VALUE.matcher(value).matches()) {
            throw new IllegalArgumentException("헤더 값은 앞뒤 공백이 없는 출력 가능한 ASCII여야 한다: " + name);
        }
        final List<Map.Entry<String, String>> added = new ArrayList<>(upgradeHeaders);
        added.add(new AbstractMap.SimpleImmutableEntry<>(name, value));
        return new Transport(webSocketPath, Collections.unmodifiableList(added));
    }

    public boolean isWebSocket() {
        return webSocketPath != null;
    }

    public @Nullable String path() {
        return webSocketPath;
    }

    List<Map.Entry<String, String>> headers() {
        return upgradeHeaders;
    }

    @Override
    public boolean equals(final @Nullable Object other) {
        return other instanceof Transport
                && Objects.equals(webSocketPath, ((Transport) other).webSocketPath)
                && upgradeHeaders.equals(((Transport) other).upgradeHeaders);
    }

    @Override
    public int hashCode() {
        return Objects.hash(webSocketPath, upgradeHeaders);
    }

    @Override
    public String toString() {
        if (webSocketPath == null) {
            return "tcp";
        }
        final String names = upgradeHeaders.isEmpty()
                ? ""
                : upgradeHeaders.stream().map(Map.Entry::getKey).collect(Collectors.joining(", ", ", headers=[", "]"));
        return "webSocket(" + webSocketPath + names + ")";
    }
}
