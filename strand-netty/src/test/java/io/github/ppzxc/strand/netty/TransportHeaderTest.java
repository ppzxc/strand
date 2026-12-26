package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TransportHeaderTest {

    private static final String WEBSOCKET_PATH = "/strand/v1";

    private static final String API_KEY = "X-Api-Key";

    private static final String SECRET = "s3cr3t";

    @Test
    void addingAHeaderReturnsANewTransportAndKeepsTheOriginal() {
        final SoftAssertions softly = new SoftAssertions();
        final Transport plain = Transport.webSocket(WEBSOCKET_PATH);

        final Transport withHeader = plain.header(API_KEY, SECRET);

        softly.assertThat(withHeader.path()).isEqualTo(WEBSOCKET_PATH);
        softly.assertThat(withHeader)
                .isNotEqualTo(plain)
                .isNotEqualTo(plain.header(API_KEY, "other"))
                .isEqualTo(plain.header(API_KEY, SECRET))
                .hasSameHashCodeAs(plain.header(API_KEY, SECRET));
        softly.assertThat(plain).isEqualTo(Transport.webSocket(WEBSOCKET_PATH));
        softly.assertAll();
    }

    @Test
    void theTextFormShowsHeaderNamesButNotValues() {
        assertThat(Transport.webSocket(WEBSOCKET_PATH)
                        .header("Authorization", SECRET)
                        .header(API_KEY, SECRET))
                .hasToString("webSocket(/strand/v1, headers=[Authorization, X-Api-Key])");
    }

    @Test
    void tcpRejectsHeaders() {
        assertThatThrownBy(adding(Transport.tcp(), API_KEY, SECRET))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "X Key", "X-Key:", "X-Key\r\nEvil", "키", "Authorization: s3cr3t"})
    void rejectsNamesThatAreNotTokensWithoutRepeatingThem(final String name) {
        final Transport transport = Transport.webSocket();

        assertThatThrownBy(adding(transport, name, SECRET))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("헤더 이름이 RFC 9110 토큰이 아니다");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Host",
                "host",
                "UPGRADE",
                "connection",
                "oRiGiN",
                "content-length",
                "Transfer-Encoding",
                "Sec-WebSocket-Key",
                "sec-websocket-protocol",
                "SEC-WEBSOCKET-ANYTHING"
            })
    void rejectsNamesTheHandshakeOwns(final String name) {
        final Transport transport = Transport.webSocket();

        assertThatThrownBy(adding(transport, name, SECRET))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(name)
                .hasMessageNotContaining(SECRET);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "s3cr3t\r\nEvil: 1",
                "s3cr3t\r",
                "s3cr3t\n",
                "s3cr3t\0",
                "s3cr3t\tx",
                "s3cr3t\u007f",
                "s3cr3t한글",
                "s3cr3t\u0085",
                " s3cr3t",
                "s3cr3t "
            })
    void rejectsValuesThatAreNotVisibleAsciiWithoutRepeatingThem(final String value) {
        final Transport transport = Transport.webSocket();

        assertThatThrownBy(adding(transport, API_KEY, value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(API_KEY)
                .hasMessageNotContaining(SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "~", "Bearer a.b-c_d/e+f=="})
    void acceptsVisibleAsciiValues(final String value) {
        final Transport plain = Transport.webSocket();

        assertThat(plain.header("x!#$%&'*+-.^_`|~9", value)).isNotEqualTo(plain);
    }

    private static ThrowingCallable adding(final Transport transport, final String name, final String value) {
        return () -> Objects.requireNonNull(transport.header(name, value));
    }
}
