package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioStrandLargeBodyTest {
    private final List<Runnable> closeables = new ArrayList<>();

    @AfterEach
    void cleanUp() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        for (final Runnable closeable : closeables) {
            closeable.run();
        }
    }

    static Stream<String> transports() {
        return Stream.of("tcp", "tls");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void concurrentLargeBodiesAreEchoedIntactAndEveryReservationIsReturned(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture.Builder spec = new AppFixture.Builder()
                .owner(settings -> {
                    settings.inboundBytes(64L << 20);
                    settings.outgoingBytes(64L << 20);
                    settings.responseBytes(64L << 20);
                })
                .frame(settings -> settings.maxSize(1_048_576))
                .payload(settings -> settings.bodyBytes(8L << 20));
        try (final AppFixture fixture = Objects.equals(transport, "tls") ? spec.tls() : spec.plain()) {
            final NioStrandServer server = fixture.serverBuilder()
                    .authenticate(c -> AuthenticationResult.accepted("p"))
                    .handler(request -> request.respond(Status.OK, request.payload()))
                    .build();
            final Listener listener = AppFixtureSupport.get(server.listen(AppFixtureSupport.anyLoopback()));
            closeables.add(listener::close);
            final NioStrandClient client = fixture.clientBuilder().build();
            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
            closeables.add(connection::abort);
            final byte[][] bodies = new byte[6][];
            final RequestHandle[] handles = new RequestHandle[bodies.length];
            final Random random = new Random(0);
            for (int i = 0; i < bodies.length; i++) {
                bodies[i] = new byte[900_000];
                random.nextBytes(bodies[i]);
            }

            fixture.requestWhenServed(connection, Request.of(TYPE, new byte[0]));
            for (int i = 0; i < bodies.length; i++) {
                handles[i] = connection.request(Request.of(TYPE, bodies[i]));
            }

            for (int i = 0; i < bodies.length; i++) {
                final RequestResult result = fixture.result(handles[i].result());
                softly.assertThat(result.status())
                        .as("status of %d (%s)", i, result.resource())
                        .isEqualTo(Status.OK);
                softly.assertThat(Arrays.equals(result.payload(), bodies[i])).isTrue();
            }
            softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).current())
                    .isZero();
            softly.assertThat(connection.resourceUsage(Resource.OUTGOING_BYTES).highWater())
                    .isGreaterThan(900_000);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertAll();
        }
    }
}
