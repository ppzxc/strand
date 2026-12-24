package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NettyStrandConnectReadinessTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void connectSucceedsOnlyAfterTheAuthenticatedPeerAndHandlerAreReady(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final AtomicReference<Object> factoryPeer = new AtomicReference<>();
        final AtomicReference<List<String>> seenMechanism = new AtomicReference<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    seenMechanism.set(Arrays.asList(
                            credentials.mechanism(), new String(credentials.secret(), StandardCharsets.UTF_8)));
                    return AuthenticationResult.accepted("user-" + credentials.mechanism());
                })
                .handlerFactory(connection -> {
                    factoryPeer.set(connection.authenticatedPeer().principal());
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder()
                .credentials(Credentials.of("BEARER", AppSupport.bytes("opaque")))
                .build();

        final NettyStrandConnection connection = AppSupport.connect(closeables, client, listener);

        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (factoryPeer.get() == null && System.nanoTime() < limit) {
            Thread.sleep(10);
        }
        softly.assertThat(factoryPeer.get()).isEqualTo("user-BEARER");
        softly.assertThat(seenMechanism.get()).containsExactly("BEARER", "opaque");
        softly.assertThat(connection.authenticatedPeer().remoteAddress()).isEqualTo(AppFixture.loopback(listener));
        softly.assertThat(NettyStrandUsageSupport.requestWhenReady(fixture, connection, AppSupport.bytes("x"))
                        .status())
                .isEqualTo(Status.OK);
        softly.assertAll();
    }
}
