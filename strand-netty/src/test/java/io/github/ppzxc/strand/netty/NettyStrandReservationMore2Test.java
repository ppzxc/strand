package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.net.InetSocketAddress;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandReservationMore2Test extends NettyStrandReservationWork2 {
    @Test
    void requiredProgressSpaceIsReservedFromTheOwnerBudgetAndRefusesTheConnectionWhenItIsShort()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerProgressConnections(1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        if (failure == null) {
            throw new AssertionError("progress space failure not reported");
        }
        final long totalConnections =
                app.resourceUsage(Resource.TOTAL_CONNECTIONS).current();
        final long preparingCount =
                app.resourceUsage(Resource.PREPARING_CONNECTIONS).current();
        first.abort();
        assertSoftly(softly -> {
            softly.assertThatCode(() -> second.get(15, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
            if (failure.cause() instanceof ResourceExhaustedException) {
                softly.assertThat(((ResourceExhaustedException) failure.cause()).resource())
                        .isEqualTo(Resource.FRAME_ASSEMBLY_BYTES);
            }
            softly.assertThat(totalConnections).isEqualTo(1);
            softly.assertThat(preparingCount).isIn(0L, 1L);
        });
    }

    @Test
    void theClientRefusesToStartAnAttemptWhenItsOwnConnectionSlotsAreUsed()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().connections(1).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));

        assertThatThrownBy(() -> second.get(15, TimeUnit.SECONDS))
                .hasRootCauseInstanceOf(ResourceExhaustedException.class);
        first.abort();
    }

    @Test
    void anUnresolvedLoopbackNameIsResolvedInsideTheResolveSlot()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(InetSocketAddress.createUnresolved(
                "localhost", ((InetSocketAddress) listener.localAddress()).getPort())));

        final long resolveHighWater =
                client.resourceUsage(Resource.RESOLVE_TASKS).highWater();
        final long resolveCurrent = client.resourceUsage(Resource.RESOLVE_TASKS).current();
        connection.abort();
        assertSoftly(softly -> {
            softly.assertThat(resolveHighWater).isEqualTo(1);
            softly.assertThat(resolveCurrent).isZero();
        });
    }

    @Test
    void closingTheListenerStopsNewConnectionsButKeepsTheRegisteredOne()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection kept = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        listener.close();

        awaitTrue(() -> {
            final CompletableFuture<NettyStrandConnection> attempt =
                    AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
            try {
                attempt.get(15, TimeUnit.SECONDS).abort();
                return false;
            } catch (ExecutionException e) {
                return e.getCause() instanceof PreparationFailedException;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            } catch (TimeoutException e) {
                throw new AssertionError(e);
            }
        });
        final RequestResult result =
                fixture.result(kept.request(Request.of(TYPE, new byte[] {1})).result());
        assertThat(result.status()).isEqualTo(Status.OK);
        kept.abort();
    }

    @Test
    void requestsQueuedBehindASlowHandlerAreNotStartedOnceTheConnectionHasEnded()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch firstEntered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger started = new AtomicInteger();
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer app = acceptingServer(server)
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {
                        started.incrementAndGet();
                        firstEntered.countDown();
                        release.await();
                    });
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("probe")), true);
        connection.request(Request.of(TYPE, bytes("b")));
        connection.request(Request.of(TYPE, bytes("c")));
        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 3);

        connection.abort();
        server.result(accepted.get(15, TimeUnit.SECONDS).closed());
        release.countDown();

        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        assertThat(started.get()).isEqualTo(1);
    }
}
