package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyPreparationBytesTest {

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AppFixture track(final AppFixture fixture) {
        closeables.add(fixture);
        return fixture;
    }

    private Listener listen(final NettyStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private static void awaitTrue(final BooleanSupplier condition) throws Exception {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(10);
        }
    }

    private static PreparationFailure failureOf(final CompletableFuture<?> stage) throws Exception {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isInstanceOf(PreparationFailedException.class);
            return ((PreparationFailedException) e.getCause()).failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    @Test
    void theClientReservesPreparationBytesBeforeResolvingAndReturnsThemWhenTheConnectionEnds() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(request -> {})
                .build();
        final Listener listener = listen(app);
        final byte[] secret = "client-secret".getBytes(StandardCharsets.UTF_8);
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .credentials(Credentials.of("TOKEN", secret))
                .build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        assertThat(client.resourceUsage(Resource.PREPARATION_BYTES).highWater()).isGreaterThanOrEqualTo(secret.length);
        connection.abort();
        clientFixture.result(connection.closed());
        awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
    }

    @Test
    void aClientWithoutEnoughPreparationBytesFailsLocallyAndReservesNothing() throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().preparationBytes(4, 4).plain());
        final NettyStrandClient client = fixture.clientBuilder()
                .credentials(Credentials.of("TOKEN", "far-too-long-for-four-bytes".getBytes(StandardCharsets.UTF_8)))
                .build();

        final PreparationFailure failure =
                failureOf(AppFixture.cf(client.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), 9))));

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.PREPARATION_BYTES);
        assertThat(client.resourceUsage(Resource.PREPARATION_BYTES).current()).isZero();
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
    }

    @Test
    void resolvedAddressesAreReservedAsPreparationBytesBeforeTheyAreKept() throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().preparationBytes(4, 4).plain());
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> new InetAddress[] {InetAddress.getLoopbackAddress()})
                .build();

        final PreparationFailure failure =
                failureOf(AppFixture.cf(client.connect(InetSocketAddress.createUnresolved("h", 9))));

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.PREPARATION_BYTES);
        awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void theResolvedAddressBytesAreReturnedOnceTheConnectionIsOpenWhileTheNameAndCredentialsStayReserved()
            throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(request -> {})
                .build();
        final Listener listener = listen(app);
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();
        final byte[] secret = "secret".getBytes(StandardCharsets.UTF_8);
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .credentials(Credentials.of("TOKEN", secret))
                .resolver(host -> new InetAddress[] {InetAddress.getLoopbackAddress()})
                .build();

        final NettyStrandConnection connection =
                AppFixture.get(client.connect(InetSocketAddress.createUnresolved("name", port)));

        awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 4 + 5 + secret.length);
        connection.abort();
        awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
    }

    @Test
    void theServerReservesTheCredentialBytesBeforeCopyingThemAndReturnsThemWhenTheVerifierReturns() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final byte[] secret = "server-side-secret".getBytes(StandardCharsets.UTF_8);
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(credentials -> {
                    entered.countDown();
                    hold.await();
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> {})
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .credentials(Credentials.of("TOKEN", secret))
                .build();
        final CompletableFuture<NettyStrandConnection> attempt =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(app.resourceUsage(Resource.PREPARATION_BYTES).current()).isEqualTo(secret.length + "TOKEN".length());
        hold.countDown();
        AppFixture.get(attempt).abort();
        awaitTrue(() -> app.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
    }

    @Test
    void theServerRefusesPreparationWhenTheCredentialBytesDoNotFit() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().preparationBytes(4, 4).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final AtomicInteger verified = new AtomicInteger();
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(credentials -> {
                    verified.incrementAndGet();
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .credentials(Credentials.of("TOKEN", "far-too-long-for-four-bytes".getBytes(StandardCharsets.UTF_8)))
                .build();
        final CompletableFuture<NettyStrandConnection> attempt =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));

        final PreparationFailure failure = failures.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(failure).isNotNull();
        assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.PREPARATION_BYTES);
        assertThat(verified).hasValue(0);
        assertThat(app.resourceUsage(Resource.AUTHENTICATION_TASKS).current()).isZero();
        assertThat(failureOf(attempt)).isNotNull();
    }
}
