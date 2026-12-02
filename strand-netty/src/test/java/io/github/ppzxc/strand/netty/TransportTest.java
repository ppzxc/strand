package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@NullMarked
class TransportTest {

    private static final String WEBSOCKET_PATH = "/strand/v1";

    @Test
    void tcpHasNoPath() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(Transport.tcp().isWebSocket()).isFalse();
        softly.assertThat(Transport.tcp().path()).isNull();
        softly.assertThat(Transport.tcp()).isEqualTo(Transport.tcp());
        softly.assertAll();
    }

    @Test
    void webSocketWithoutAPathUsesSlash() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(Transport.webSocket().isWebSocket()).isTrue();
        softly.assertThat(Transport.webSocket().path()).isEqualTo("/");
        softly.assertThat(Transport.webSocket()).isEqualTo(Transport.webSocket("/"));
        softly.assertAll();
    }

    @Test
    void webSocketKeepsTheGivenPath() {
        final SoftAssertions softly = new SoftAssertions();

        final Transport transport = Transport.webSocket(WEBSOCKET_PATH);
        softly.assertThat(transport.path()).isEqualTo(WEBSOCKET_PATH);
        softly.assertThat(transport).isNotEqualTo(Transport.tcp()).isNotEqualTo(Transport.webSocket());
        softly.assertThat(transport.hashCode())
                .isEqualTo(Transport.webSocket(WEBSOCKET_PATH).hashCode());
        softly.assertThat(transport.toString()).contains(WEBSOCKET_PATH);
        softly.assertThat(Transport.tcp().toString()).isEqualTo("tcp");
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "strand", "/a b", "/a?x=1", "/a#f", "/한글", "/a\n"})
    void rejectsPathsThatAreNotRequestPaths(final String path) {
        assertThatThrownBy(() -> Transport.webSocket(path)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullPath() {
        assertThatThrownBy(() -> Transport.webSocket(null)).isInstanceOf(NullPointerException.class);
    }
}
