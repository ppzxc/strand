package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NioPingRoundTripTest extends NioUsageFixture {
    @ParameterizedTest
    @MethodSource("transports")
    void anIdleConnectionReportsTheRoundTripOfItsLastPing(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = fixture(transport)) {
            final Listener listener =
                    listen(acceptingServer(fixture).handler(request -> {}).build());
            final NioStrandConnection connection = connect(
                    fixture.clientBuilder()
                            .idlePingInterval(Duration.ofMillis(20))
                            .build(),
                    listener);

            awaitTrue(() -> connection.lastPingRoundTrip().isPresent());

            assertThat(connection.lastPingRoundTrip())
                    .hasValueSatisfying(time -> assertThat(time).isBetween(Duration.ofNanos(1), Duration.ofSeconds(5)));
        }
    }

    @Test
    void aConnectionThatHasNotSentAPingHasNoRoundTrip()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixtureFactory.plain()) {
            final Listener listener = listen(
                    acceptingServer(fixture).handler(NioTestFixture::request).build());
            final NioStrandConnection connection = connect(
                    fixture.clientBuilder().idlePingInterval(Duration.ZERO).build(), listener);

            requestWhenReady(fixture, connection, bytes("x"));

            assertThat(connection.lastPingRoundTrip()).isEmpty();
        }
    }
}
