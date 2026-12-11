package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.buffer.UnpooledByteBufAllocator;
import java.io.IOException;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class NettyStrandBufferOwnershipTest {

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<Arguments> transports() {
        return Stream.of(
                Arguments.of("tcp", (Function<AppFixture.LimitSpec, AppFixture>) AppFixture.LimitSpec::plain),
                Arguments.of("tls", (Function<AppFixture.LimitSpec, AppFixture>) AppFixture.LimitSpec::tls));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("transports")
    void everyInternalBufferIsReturnedWhenTheChannelIsCleanedUp(
            final String transport, final Function<AppFixture.LimitSpec, AppFixture> createFixture)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().maxFrameSize(1_048_576).bodyBytes(8L << 20);
        final AppFixture fixture = closeables.track(createFixture.apply(spec));
        final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .allocator(allocator)
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                })
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        final NettyStrandClient client =
                fixture.clientBuilder().allocator(allocator).build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final SoftAssertions softly = new SoftAssertions();
        final byte[][] bodies = new byte[4][];
        final RequestHandle[] handles = new RequestHandle[bodies.length];
        final Random random = new Random(0);
        fixture.requestWhenServed(connection, Request.of(TYPE, new byte[0]));
        for (int i = 0; i < bodies.length; i++) {
            bodies[i] = new byte[700_000];
            random.nextBytes(bodies[i]);
            handles[i] = connection.request(Request.of(TYPE, bodies[i]));
        }
        for (int i = 0; i < bodies.length; i++) {
            final RequestResult result = fixture.result(handles[i].result());
            softly.assertThat(result.status()).isEqualTo(Status.OK);
            softly.assertThat(Arrays.equals(result.payload(), bodies[i])).isTrue();
        }
        final NettyStrandConnection peer = AppFixture.get(accepted);

        connection.close();
        fixture.result(connection.closed());
        fixture.result(peer.closed());

        softly.assertThat(allocator.metric().usedDirectMemory()).isZero();
        softly.assertThat(allocator.metric().usedHeapMemory()).isZero();
        softly.assertAll();
    }
}
