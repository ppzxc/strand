package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NettyPingRoundTripTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    static Stream<Transport> transports() {
        return Stream.of(Transport.tcp(), Transport.webSocket());
    }

    @ParameterizedTest
    @MethodSource("transports")
    void anIdleConnectionReportsTheRoundTripOfItsLastPing(final Transport transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.tls());
        final NettyStrandConnection connection = connect(fixture, transport, Duration.ofMillis(20));

        AppSupport.awaitTrue(() -> connection.lastPingRoundTrip().isPresent());

        assertThat(connection.lastPingRoundTrip())
                .hasValueSatisfying(time -> assertThat(time).isBetween(Duration.ofNanos(1), Duration.ofSeconds(5)));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aConnectionThatHasNotSentAPingHasNoRoundTrip(final Transport transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandConnection connection = connect(fixture, transport, Duration.ZERO);

        NettyWebSocketTlsSupport.probe(fixture, connection);

        assertThat(connection.lastPingRoundTrip()).isEmpty();
    }

    @Test
    void theRoundTripIsMeasuredFromWritingTheIdlePingToReadingItsAcknowledgement()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyEngineRig rig = closeables.track(
                NettyEngineRig.client(new NettyEngineRig.Tuning().config(config -> config.idleIntervalMs(3_000))));
        final NettyStrandConnection connection = rig.local().connection();
        rig.testChannel().mute();
        rig.loop().tick(3_000);
        final byte[] acknowledgement = rig.peer().receive(rig.testChannel().swallowedBytes());
        softly.assertThat(connection.lastPingRoundTrip()).isEmpty();

        rig.loop().advanceClock(Duration.ofMillis(7));
        rig.loop().inject(acknowledgement);
        rig.loop().settleLoop();

        softly.assertThat(connection.lastPingRoundTrip()).contains(Duration.ofMillis(7));
        softly.assertAll();
    }

    private NettyStrandConnection connect(
            final AppFixture fixture, final Transport transport, final Duration idlePingInterval)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(AppSupport.acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build()
                .listen(AppSupport.anyLoopback(), transport));
        closeables.track(listener::close);
        final NettyStrandConnection connection = AppFixture.get(fixture.clientBuilder()
                .idlePingInterval(idlePingInterval)
                .build()
                .connect(AppSupport.loopback(listener), transport));
        closeables.track(connection::abort);
        return connection;
    }
}
