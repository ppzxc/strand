package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NoCodecTest {

    @Test
    void theCodecIsNotOnThisClasspath() {
        assertThatThrownBy(() -> Class.forName("io.netty.handler.codec.http.HttpServerCodec"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void tcpWorksWithoutTheCodec() throws InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixture.plain()) {
            final NettyStrandServer server = fixture.serverBuilder()
                    .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                    .handler(request -> request.respond(Status.OK, request.payload()))
                    .build();
            final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
            final NettyStrandConnection connection =
                    AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
            try {
                RequestResult result = probe(fixture, connection);
                final long limit = System.nanoTime() + 15_000_000_000L;
                while (result.status() == Status.UNAVAILABLE && System.nanoTime() < limit) {
                    Thread.sleep(10);
                    result = probe(fixture, connection);
                }
                final RequestResult completedResult = result;
                assertSoftly(softly -> {
                    softly.assertThat(completedResult.status()).isEqualTo(Status.OK);
                    softly.assertThat(completedResult.payload()).containsExactly(7);
                });
            } finally {
                connection.abort();
                listener.close();
            }
        }
    }

    @Test
    void choosingWebSocketFailsWithAClearError() throws InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixture.plain()) {
            final NettyStrandServer server = fixture.serverBuilder()
                    .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                    .handler(request -> request.respond(Status.OK, request.payload()))
                    .build();
            final NettyStrandClient client = fixture.clientBuilder().build();
            final InetSocketAddress address = AppFixture.anyLoopback();
            final SoftAssertions softly = new SoftAssertions();

            softly.assertThatThrownBy(() -> server.listen(address, Transport.webSocket()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("netty-codec-http");
            softly.assertThatThrownBy(() -> client.connect(address, Transport.webSocket()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("netty-codec-http");
            softly.assertThatThrownBy(() -> client.connectAttempt(address, Transport.webSocket("/strand")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("netty-codec-http");
            softly.assertAll();
        }
    }

    private static RequestResult probe(final AppFixture fixture, final NettyStrandConnection connection)
            throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(
                connection.request(Request.of(TYPE, new byte[] {7})).result());
    }
}
