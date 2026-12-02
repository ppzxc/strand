package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.util.Arrays;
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
class NettyStrandLargeBodyTest {

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<String> transports() {
        return Stream.of("tcp", "tls");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void concurrentLargeBodiesAreEchoedIntactAndEveryReservationIsReturned(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().maxFrameSize(1_048_576).bodyBytes(8L << 20);
        final AppFixture fixture = closeables.track(Objects.equals(transport, "tls") ? spec.tls() : spec.plain());
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.track(connection::abort);
        final byte[][] bodies = new byte[6][];
        final RequestHandle[] handles = new RequestHandle[bodies.length];
        final SoftAssertions softly = new SoftAssertions();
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
