package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class OwnerLimitRaceTest {
    private static final int CONNECTIONS = 4;
    private static final int PER_CONNECTION = 8;
    private static final int SENT = CONNECTIONS * PER_CONNECTION;
    private static final int OWNER_LIMIT = 10;
    private static final int ROUNDS = 40;
    private static final Set<Resource> OWNER_RESOURCES = EnumSet.complementOf(EnumSet.of(
            Resource.PEER_FRAME_SIZE,
            Resource.TRANSPORTS,
            Resource.LISTENERS,
            Resource.TIMERS,
            Resource.UNRELEASED_HANDLERS));

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static LimitSpec limits() {
        return new LimitSpec().perConnection(PER_CONNECTION).connections(CONNECTIONS);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void concurrentIncomingRequestsFillTheOwnerLimitExactly(final RigKind kind) {
        final List<RequestResult> refused = saturate(kind, limits().ownerIncomingCount(OWNER_LIMIT), limits());

        assertThat(refused).extracting(RequestResult::certainty).containsOnly(Certainty.NOT_PROCESSED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void concurrentOutgoingRequestsFillTheOwnerLimitExactly(final RigKind kind) {
        final List<RequestResult> refused = saturate(kind, limits(), limits().ownerOutgoingCount(OWNER_LIMIT));

        assertSoftly(softly -> {
            softly.assertThat(refused).extracting(RequestResult::certainty).containsOnly(Certainty.NOT_PROCESSED);
            softly.assertThat(refused).extracting(RequestResult::status).containsOnly(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(refused)
                    .extracting(RequestResult::resource)
                    .containsOnly(Optional.of(Resource.OUTGOING_REQUESTS));
        });
    }

    private List<RequestResult> saturate(
            final RigKind kind, final LimitSpec serverLimits, final LimitSpec clientLimits) {
        final AppRig serverRig = closeables.track(kind.open(serverLimits));
        final AppRig clientRig = closeables.track(kind.open(clientLimits));
        final Queue<AppTypes.Inbound> held = new ConcurrentLinkedQueue<>();
        final AppTypes.Server server = serverRig.server(new AppRig.ServerSetup().handler(held::add));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Client client = clientRig.client();
        final List<AppTypes.Connection> connections = new ArrayList<>();
        for (int i = 0; i < CONNECTIONS; i++) {
            final AppTypes.Connection connection = AppWait.get(client.connect(listener.address()));
            closeables.track(connection::abort);
            connections.add(connection);
        }

        final List<RequestResult> refused = new ArrayList<>();
        final UsageWatch serverUsage = new UsageWatch(serverRig.pool, server::usage, OWNER_RESOURCES);
        final UsageWatch clientUsage = new UsageWatch(clientRig.pool, client::usage, OWNER_RESOURCES);
        closeables.track(serverUsage::stop);
        closeables.track(clientUsage::stop);
        for (int round = 0; round < ROUNDS; round++) {
            refused.addAll(fillOnce(clientRig, connections, held));
            awaitTrue(() -> server.usage(Resource.INCOMING_REQUESTS).current() == 0
                    && client.usage(Resource.OUTGOING_REQUESTS).current() == 0);
        }
        serverUsage.stopAndVerify();
        clientUsage.stopAndVerify();

        connections.forEach(AppTypes.Connection::abort);
        for (final Resource resource : OWNER_RESOURCES) {
            awaitTrue(() -> server.usage(resource).current() == 0);
            awaitTrue(() -> client.usage(resource).current() == 0);
        }
        return refused;
    }

    private static List<RequestResult> fillOnce(
            final AppRig rig, final List<AppTypes.Connection> connections, final Queue<AppTypes.Inbound> held) {
        final CountDownLatch start = new CountDownLatch(1);
        final List<CompletableFuture<List<RequestHandle>>> senders = connections.stream()
                .map(connection -> CompletableFuture.supplyAsync(() -> sendAll(connection, start), rig.pool))
                .collect(Collectors.toList());
        start.countDown();
        final List<RequestHandle> handles =
                senders.stream().flatMap(sender -> AppWait.get(sender).stream()).collect(Collectors.toList());

        awaitTrue(() -> held.size() + doneCount(handles) >= SENT);
        final List<RequestResult> refused = handles.stream()
                .filter(handle -> handle.result().isDone())
                .map(handle -> handle.result().resultNow())
                .collect(Collectors.toList());
        assertThat(held).hasSize(OWNER_LIMIT);
        assertThat(refused).hasSize(SENT - OWNER_LIMIT);

        for (AppTypes.Inbound request = held.poll(); request != null; request = held.poll()) {
            request.respond(Status.OK, request.payload());
        }
        awaitTrue(() -> doneCount(handles) == SENT);
        return refused;
    }

    private static List<RequestHandle> sendAll(final AppTypes.Connection connection, final CountDownLatch start) {
        AppWait.awaitStart(start);
        final List<RequestHandle> handles = new ArrayList<>();
        for (int i = 0; i < PER_CONNECTION; i++) {
            handles.add(connection.request(Request.of(TYPE, new byte[] {1}), RequestOptions.noDeadline()));
        }
        return handles;
    }

    private static long doneCount(final List<RequestHandle> handles) {
        return handles.stream().filter(handle -> handle.result().isDone()).count();
    }
}
