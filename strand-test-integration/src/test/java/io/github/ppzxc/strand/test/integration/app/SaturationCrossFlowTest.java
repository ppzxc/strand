package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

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
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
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

    private static RequestResult await(final AppRig rig, final RequestHandle handle) {
        return rig.result(handle.result());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void perConnectionSaturationKeepsCancelResultAndCloseProgressingAndReturnsEveryReservation(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open(new LimitSpec().perConnection(2)));
        final List<AppTypes.Inbound> held = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(held::add));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Client client = rig.client();
        final AppTypes.Connection connection = AppWait.get(client.connect(listener.address()));
        closeables.track(connection::abort);

        final RequestHandle first = connection.request(request("one"), RequestOptions.noDeadline());
        final RequestHandle second = connection.request(request("two"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 2);
        final RequestHandle overflow = connection.request(request("three"), RequestOptions.noDeadline());

        final RequestResult refused = await(rig, overflow);
        final int refusedStatus = refused.status();
        final Certainty refusedCertainty = refused.certainty();
        final Optional<Resource> refusedResource = refused.resource();
        final int heldAtOverflow = held.size();
        final long outboundAtMax = connection.usage(Resource.OUTGOING_REQUESTS).current();
        final long rejections = connection.usage(Resource.OUTGOING_REQUESTS).rejections();

        first.cancel();
        final RequestResult cancelled = await(rig, first);
        final int cancelledStatus = cancelled.status();
        awaitTrue(() -> held.get(0).ended().isDone());
        final boolean peerReset = held.get(0).ended().resultNow().isPeerReset();
        awaitTrue(() -> connection.usage(Resource.OUTGOING_REQUESTS).current() == 1);
        final long outboundAfter = connection.usage(Resource.OUTGOING_REQUESTS).current();
        final RequestHandle third = connection.request(request("four"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 3);
        final boolean thirdPending = !third.result().isDone();
        final long highWater = connection.usage(Resource.OUTGOING_REQUESTS).highWater();

        final AcceptanceKind responseKind = rig.result(
                        held.get(1).respond(Status.OK, "answer".getBytes(StandardCharsets.UTF_8)))
                .kind();
        final RequestResult answered = await(rig, second);
        final int answeredStatus = answered.status();
        final Certainty answeredCertainty = answered.certainty();
        final String answerBody = new String(answered.payload(), StandardCharsets.UTF_8);

        final AtomicBoolean pendingOnClose = new AtomicBoolean();
        connection.closed().observe(notice -> pendingOnClose.set(third.result().isDone()));
        connection.abort();
        awaitTrue(() -> connection.closed().isDone());
        final boolean thirdDone = third.result().isDone();
        awaitTrue(() -> held.get(2).connection().closed().isDone());
        awaitTrue(pendingOnClose::get);
        final RequestResult disconnected = third.result().resultNow();
        final Certainty finalCertainty = disconnected.certainty();
        final RequestResult firstResult = first.result().resultNow();
        final RequestResult secondResult = second.result().resultNow();

        for (final Resource resource : REQUEST_RESOURCES) {
            awaitTrue(() -> client.usage(resource).current() == 0);
            awaitTrue(() -> server.usage(resource).current() == 0);
        }
        awaitTrue(() -> client.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertSoftly(softly -> {
            softly.assertThat(refusedStatus).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(refusedCertainty).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(refusedResource).hasValue(Resource.OUTGOING_REQUESTS);
            softly.assertThat(heldAtOverflow).isEqualTo(2);
            softly.assertThat(outboundAtMax).isEqualTo(2);
            softly.assertThat(rejections).isEqualTo(1);
            softly.assertThat(cancelledStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(peerReset).isTrue();
            softly.assertThat(outboundAfter).isEqualTo(1);
            softly.assertThat(thirdPending).isTrue();
            softly.assertThat(highWater).isEqualTo(2);
            softly.assertThat(responseKind).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(answeredStatus).isEqualTo(Status.OK);
            softly.assertThat(answeredCertainty).isEqualTo(Certainty.RESPONSE);
            softly.assertThat(answerBody).isEqualTo("answer");
            softly.assertThat(thirdDone).isTrue();
            softly.assertThat(finalCertainty).isEqualTo(Certainty.UNKNOWN);
            softly.assertThat(firstResult).isSameAs(cancelled);
            softly.assertThat(secondResult).isSameAs(answered);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void ownerWideSaturationAcrossConnectionsKeepsCancelAndCloseProgressingAndKeepsTheOwnerLimit(final RigKind kind) {

        final AppRig rig = closeables.track(
                kind.open(new LimitSpec().perConnection(4).connections(2).ownerOutgoingCount(2)));
        final List<AppTypes.Inbound> held = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(held::add));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Client client = rig.client();
        final AppTypes.Connection firstConnection = AppWait.get(client.connect(listener.address()));
        closeables.track(firstConnection::abort);
        final AppTypes.Connection secondConnection = AppWait.get(client.connect(listener.address()));
        closeables.track(secondConnection::abort);

        final RequestHandle firstRequest = firstConnection.request(request("a1"), RequestOptions.noDeadline());
        final RequestHandle secondRequest = firstConnection.request(request("a2"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 2);
        final RequestResult refused =
                await(rig, secondConnection.request(request("b-refused"), RequestOptions.noDeadline()));
        final int refusedStatus = refused.status();
        final Certainty refusedCertainty = refused.certainty();
        final Optional<Resource> refusedResource = refused.resource();
        final long ownerLimit = client.usage(Resource.OUTGOING_REQUESTS).limit();
        final long currentAtLimit = client.usage(Resource.OUTGOING_REQUESTS).current();
        final long rejections = client.usage(Resource.OUTGOING_REQUESTS).rejections();

        firstRequest.cancel();
        final int cancelledStatus = await(rig, firstRequest).status();
        awaitTrue(() -> client.usage(Resource.OUTGOING_REQUESTS).current() == 1);
        final RequestHandle otherRequest = secondConnection.request(request("b1"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 3);
        final boolean otherPending = !otherRequest.result().isDone();
        final long limitBeforeClose = client.usage(Resource.OUTGOING_REQUESTS).highWater();

        firstConnection.abort();
        secondConnection.abort();
        awaitTrue(() ->
                firstConnection.closed().isDone() && secondConnection.closed().isDone());
        final boolean secondDone = secondRequest.result().isDone();
        final boolean otherDone = otherRequest.result().isDone();
        final Certainty secondCertainty = secondRequest.result().resultNow().certainty();
        awaitTrue(() -> client.usage(Resource.OUTGOING_REQUESTS).current() == 0);
        awaitTrue(() -> client.usage(Resource.OUTGOING_BYTES).current() == 0);
        awaitTrue(() -> server.usage(Resource.INCOMING_REQUESTS).current() == 0);
        awaitTrue(() -> server.usage(Resource.INCOMING_BYTES).current() == 0);
        awaitTrue(() -> client.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        final long finalHighWater = client.usage(Resource.OUTGOING_REQUESTS).highWater();
        assertSoftly(softly -> {
            softly.assertThat(refusedStatus).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(refusedCertainty).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(refusedResource).hasValue(Resource.OUTGOING_REQUESTS);
            softly.assertThat(ownerLimit).isEqualTo(2);
            softly.assertThat(currentAtLimit).isEqualTo(2);
            softly.assertThat(rejections).isGreaterThanOrEqualTo(1);
            softly.assertThat(cancelledStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(otherPending).isTrue();
            softly.assertThat(limitBeforeClose).isEqualTo(2);
            softly.assertThat(secondDone).isTrue();
            softly.assertThat(otherDone).isTrue();
            softly.assertThat(secondCertainty).isEqualTo(Certainty.UNKNOWN);
            softly.assertThat(finalHighWater).isEqualTo(2);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void responseAndObservationSaturationKeepCancelResultAndCloseProgressing(final RigKind kind) {

        final AppRig rig = closeables.track(kind.open(
                new LimitSpec().perConnection(4).bodyBytes(16, 1 << 20).observations(1, 64)));
        final List<AppTypes.Inbound> held = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(held::add));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final AppTypes.Client client = rig.client();
        final AppTypes.Connection connection = AppWait.get(client.connect(listener.address()));
        closeables.track(connection::abort);
        final RequestHandle handle = connection.request(request("hold"), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 1);

        final Observation first = handle.result().observe(result -> {});
        final Observation refused = handle.result().observe(result -> {});
        final boolean refusalDone = refused.isDone();
        final boolean hasRefusalFailure = refused.failureNow().isPresent();
        final long rejects = connection.usage(Resource.OBSERVATIONS).rejections();
        final boolean requestPending = !handle.result().isDone();

        final ResponseAcceptance shortage = rig.result(held.get(0).respond(Status.OK, new byte[64]));
        final AcceptanceKind shortageKind = shortage.kind();
        final Optional<Resource> shortageResource = shortage.resource();

        handle.cancel();

        awaitTrue(() -> handle.result().isDone());
        final RequestResult cancelled = handle.result().resultNow();
        final int cancelledStatus = cancelled.status();
        awaitTrue(() -> held.get(0).ended().isDone());
        awaitTrue(() -> server.usage(Resource.OBSERVATIONS).current() == 0);
        final AcceptanceKind endKind =
                rig.result(held.get(0).respond(Status.OK, new byte[1])).kind();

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
        final RequestResult finalResult = handle.result().resultNow();
        assertSoftly(softly -> {
            softly.assertThat(refusalDone).isTrue();
            softly.assertThat(hasRefusalFailure).isTrue();
            softly.assertThat(rejects).isEqualTo(1);
            softly.assertThat(requestPending).isTrue();
            softly.assertThat(shortageKind).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
            softly.assertThat(shortageResource).hasValue(Resource.RESPONSE_BYTES);
            softly.assertThat(cancelledStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(endKind).isEqualTo(AcceptanceKind.REQUEST_ENDED);
            softly.assertThat(finalResult).isSameAs(cancelled);
        });
    }
}
