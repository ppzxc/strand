package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.Rig.TYPE;
import static io.github.ppzxc.strand.integration.app.Rig.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class SaturationCrossFlowTest {
    private static final Resource[] REQUEST_RESOURCES = {
        Resource.OUTGOING_REQUESTS,
        Resource.OUTGOING_BYTES,
        Resource.INCOMING_REQUESTS,
        Resource.INCOMING_BYTES,
        Resource.RESPONSE_BYTES,
        Resource.HANDLER_TASKS
    };

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static Request request(final String text) {
        return Request.of(TYPE, text.getBytes(StandardCharsets.UTF_8));
    }

    private static RequestResult await(final Rig rig, final RequestHandle handle) {
        return rig.result(handle.result());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void perConnectionSaturationKeepsCancelResultAndCloseProgressingAndReturnsEveryReservation(final RigKind kind) {
        final Rig rig = closeables.track(kind.open(new Spec().perConnection(2)));
        final List<App.In> held = new CopyOnWriteArrayList<>();
        final App.Server server = rig.server(new Rig.ServerSetup().handler(held::add));
        final App.Lsn listener = Rig.get(server.listen());
        closeables.track(listener::close);
        final App.Client client = rig.client();
        final App.Conn connection = Rig.get(client.connect(listener.address()));
        closeables.track(connection::abort);

        final RequestHandle first = connection.request(request("one"), RequestOptions.noDeadline());
        final RequestHandle second = connection.request(request("two"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 2);
        final RequestHandle overflow = connection.request(request("three"), RequestOptions.noDeadline());

        final RequestResult refused = await(rig, overflow);
        assertThat(refused.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(refused.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        assertThat(held).hasSize(2);
        assertThat(connection.usage(Resource.OUTGOING_REQUESTS).current()).isEqualTo(2);
        assertThat(connection.usage(Resource.OUTGOING_REQUESTS).rejections()).isEqualTo(1);

        first.cancel();
        final RequestResult cancelled = await(rig, first);
        assertThat(cancelled.status()).isEqualTo(Status.CANCELLED);
        awaitTrue(() -> held.get(0).ended().isDone());
        assertThat(held.get(0).ended().resultNow().isPeerReset()).isTrue();
        awaitTrue(() -> connection.usage(Resource.OUTGOING_REQUESTS).current() == 1);
        final RequestHandle third = connection.request(request("four"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 3);
        assertThat(third.result().isDone()).isFalse();
        assertThat(connection.usage(Resource.OUTGOING_REQUESTS).highWater()).isEqualTo(2);

        assertThat(rig.result(held.get(1).respond(Status.OK, "answer".getBytes(StandardCharsets.UTF_8)))
                        .kind())
                .isEqualTo(AcceptanceKind.ACCEPTED);
        final RequestResult answered = await(rig, second);
        assertThat(answered.status()).isEqualTo(Status.OK);
        assertThat(answered.certainty()).isEqualTo(Certainty.RESPONSE);
        assertThat(new String(answered.payload(), StandardCharsets.UTF_8)).isEqualTo("answer");

        final AtomicBoolean pendingOnClose = new AtomicBoolean();
        connection.closed().observe(notice -> pendingOnClose.set(third.result().isDone()));
        connection.abort();
        awaitTrue(() -> connection.closed().isDone());
        assertThat(third.result().isDone()).isTrue();
        awaitTrue(() -> held.get(2).connection().closed().isDone());
        awaitTrue(pendingOnClose::get);
        final RequestResult disconnected = third.result().resultNow();
        assertThat(disconnected.certainty()).isEqualTo(Certainty.UNKNOWN);
        assertThat(first.result().resultNow()).isSameAs(cancelled);
        assertThat(second.result().resultNow()).isSameAs(answered);

        for (final Resource resource : REQUEST_RESOURCES) {
            awaitTrue(() -> client.usage(resource).current() == 0);
            awaitTrue(() -> server.usage(resource).current() == 0);
        }
        awaitTrue(() -> client.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void ownerWideSaturationAcrossConnectionsKeepsCancelAndCloseProgressingAndKeepsTheOwnerLimit(final RigKind kind) {

        final Rig rig = closeables.track(
                kind.open(new Spec().perConnection(4).connections(2).ownerOutgoingCount(2)));
        final List<App.In> held = new CopyOnWriteArrayList<>();
        final App.Server server = rig.server(new Rig.ServerSetup().handler(held::add));
        final App.Lsn listener = Rig.get(server.listen());
        closeables.track(listener::close);
        final App.Client client = rig.client();
        final App.Conn firstConnection = Rig.get(client.connect(listener.address()));
        closeables.track(firstConnection::abort);
        final App.Conn secondConnection = Rig.get(client.connect(listener.address()));
        closeables.track(secondConnection::abort);

        final RequestHandle firstRequest = firstConnection.request(request("a1"), RequestOptions.noDeadline());
        final RequestHandle secondRequest = firstConnection.request(request("a2"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 2);
        final RequestResult refused =
                await(rig, secondConnection.request(request("b-refused"), RequestOptions.noDeadline()));

        assertThat(refused.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(refused.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        assertThat(client.usage(Resource.OUTGOING_REQUESTS).limit()).isEqualTo(2);
        assertThat(client.usage(Resource.OUTGOING_REQUESTS).current()).isEqualTo(2);
        assertThat(client.usage(Resource.OUTGOING_REQUESTS).rejections()).isGreaterThanOrEqualTo(1);

        firstRequest.cancel();
        assertThat(await(rig, firstRequest).status()).isEqualTo(Status.CANCELLED);
        awaitTrue(() -> client.usage(Resource.OUTGOING_REQUESTS).current() == 1);
        final RequestHandle otherRequest = secondConnection.request(request("b1"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 3);
        assertThat(otherRequest.result().isDone()).isFalse();
        assertThat(client.usage(Resource.OUTGOING_REQUESTS).highWater()).isEqualTo(2);

        firstConnection.abort();
        secondConnection.abort();
        awaitTrue(() ->
                firstConnection.closed().isDone() && secondConnection.closed().isDone());
        assertThat(secondRequest.result().isDone()).isTrue();
        assertThat(otherRequest.result().isDone()).isTrue();
        assertThat(secondRequest.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        awaitTrue(() -> client.usage(Resource.OUTGOING_REQUESTS).current() == 0);
        awaitTrue(() -> client.usage(Resource.OUTGOING_BYTES).current() == 0);
        awaitTrue(() -> server.usage(Resource.INCOMING_REQUESTS).current() == 0);
        awaitTrue(() -> server.usage(Resource.INCOMING_BYTES).current() == 0);
        awaitTrue(() -> client.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(client.usage(Resource.OUTGOING_REQUESTS).highWater()).isEqualTo(2);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void responseAndObservationSaturationKeepCancelResultAndCloseProgressing(final RigKind kind) {

        final Rig rig = closeables.track(
                kind.open(new Spec().perConnection(4).bodyBytes(16, 1 << 20).observations(1, 64)));
        final List<App.In> held = new CopyOnWriteArrayList<>();
        final App.Server server = rig.server(new Rig.ServerSetup().handler(held::add));
        final App.Lsn listener = Rig.get(server.listen());
        closeables.track(listener::close);
        final App.Client client = rig.client();
        final App.Conn connection = Rig.get(client.connect(listener.address()));
        closeables.track(connection::abort);
        final RequestHandle handle = connection.request(request("hold"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 1);

        final Observation first = handle.result().observe(result -> {});
        final Observation refused = handle.result().observe(result -> {});
        assertThat(refused.isDone()).isTrue();
        assertThat(refused.failureNow()).isPresent();
        assertThat(connection.usage(Resource.OBSERVATIONS).rejections()).isEqualTo(1);
        assertThat(handle.result().isDone()).isFalse();

        final ResponseAcceptance shortage = rig.result(held.get(0).respond(Status.OK, new byte[64]));
        assertThat(shortage.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
        assertThat(shortage.resource()).hasValue(Resource.RESPONSE_BYTES);

        handle.cancel();

        awaitTrue(() -> handle.result().isDone());
        final RequestResult cancelled = handle.result().resultNow();
        assertThat(cancelled.status()).isEqualTo(Status.CANCELLED);
        awaitTrue(() -> held.get(0).ended().isDone());
        assertThat(rig.result(held.get(0).respond(Status.OK, new byte[1])).kind())
                .isEqualTo(AcceptanceKind.REQUEST_ENDED);

        connection.abort();
        awaitTrue(() -> connection.closed().isDone());
        awaitTrue(() -> held.get(0).connection().closed().isDone());
        awaitTrue(first::isDone);
        for (final Resource resource : new Resource[] {
            Resource.OBSERVATIONS,
            Resource.OUTGOING_BYTES,
            Resource.OUTGOING_REQUESTS,
            Resource.RESPONSE_BYTES,
            Resource.INCOMING_BYTES
        }) {
            awaitTrue(() -> client.usage(resource).current() == 0);
            awaitTrue(() -> server.usage(resource).current() == 0);
        }
        assertThat(handle.result().resultNow()).isSameAs(cancelled);
    }
}
