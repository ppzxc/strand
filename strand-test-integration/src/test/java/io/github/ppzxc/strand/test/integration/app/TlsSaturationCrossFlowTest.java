package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class TlsSaturationCrossFlowTest {
    private static final int PAYLOAD = 8 * 1024;
    private static final int SENT = 3000;

    private static final Resource[] TRACKED = {
        Resource.OUTGOING_REQUESTS,
        Resource.OUTGOING_BYTES,
        Resource.INCOMING_REQUESTS,
        Resource.INCOMING_BYTES,
        Resource.RESPONSE_BYTES,
        Resource.HANDLER_TASKS,
        Resource.OBSERVATIONS,
        Resource.FRAME_ASSEMBLY_BYTES,
        Resource.CONTROL_OUTPUT_BYTES,
        Resource.RESULT_EVENT_BYTES,
        Resource.TLS_PLAINTEXT_BYTES,
        Resource.TLS_CIPHERTEXT_BYTES,
        Resource.TLS_CONTROL_BYTES,
        Resource.TOTAL_CONNECTIONS
    };

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.tls();
    }

    private static Request request(final byte[] payload) {
        return Request.of(TYPE, payload);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void ciphertextSaturationKeepsCancelResultAndCloseProgressingAndKeepsLimits(final RigKind kind)
            throws IOException, InterruptedException {
        final AppRig rig = closeables.track(kind.open(
                new LimitSpec().perConnection(SENT + 8).owner(SENT + 8).bodyBytes(1L << 30, 1L << 31)));
        final List<AppTypes.Inbound> held = new CopyOnWriteArrayList<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(held::add));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final PausableRelay relay = closeables.track(new PausableRelay(listener.address()));
        final AppTypes.Client client = rig.client();
        final AppTypes.Connection connection = AppWait.get(client.connect(relay.address()));
        closeables.track(connection::abort);

        final RequestHandle answeredHandle =
                connection.request(request("first".getBytes(StandardCharsets.UTF_8)), RequestOptions.noDeadline());
        awaitTrue(() -> held.size() == 1);
        final AcceptanceKind acceptance = rig.result(
                        held.get(0).respond(Status.OK, "answer".getBytes(StandardCharsets.UTF_8)))
                .kind();
        final RequestResult answered = rig.result(answeredHandle.result());
        final int answeredStatus = answered.status();

        relay.pauseClientToServer();
        final List<RequestHandle> sent = new ArrayList<>();
        final byte[] payload = new byte[PAYLOAD];
        for (int i = 0; i < SENT; i++) {
            sent.add(connection.request(request(payload), RequestOptions.noDeadline()));
        }
        awaitStable(held);
        final int delivered = held.size();
        final RequestHandle stuck = sent.get(SENT - 1);
        requireSaturated(delivered, stuck);
        stuck.cancel();
        awaitTrue(() -> stuck.result().isDone());
        final RequestResult cancelled = stuck.result().resultNow();
        final int cancelledStatus = cancelled.status();

        connection.abort();
        awaitTrue(() -> connection.closed().isDone());
        for (final RequestHandle handle : sent) {
            awaitTrue(() -> handle.result().isDone());
        }
        final RequestResult stuckAfterClose = stuck.result().resultNow();
        final RequestResult answeredResult = answeredHandle.result().resultNow();
        final Certainty queuedCertainty =
                sent.get(SENT - 2).result().resultNow().certainty();

        relay.close();
        for (final Resource resource : TRACKED) {
            awaitTrue(() -> client.usage(resource).current() == 0);
            awaitTrue(() -> server.usage(resource).current() == 0);
        }
        final long cipherHigh = client.usage(Resource.TLS_CIPHERTEXT_BYTES).highWater();
        assertSoftly(softly -> {
            softly.assertThat(acceptance).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(answeredStatus).isEqualTo(Status.OK);
            softly.assertThat(cancelledStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(stuckAfterClose).isSameAs(cancelled);
            softly.assertThat(answeredResult).isSameAs(answered);
            softly.assertThat(queuedCertainty).isIn(Certainty.UNKNOWN, Certainty.NOT_PROCESSED);
            for (final Resource resource : TRACKED) {
                softly.assertThat(client.usage(resource).highWater())
                        .as("client %s", resource)
                        .isLessThanOrEqualTo(client.usage(resource).limit());
                softly.assertThat(server.usage(resource).highWater())
                        .as("server %s", resource)
                        .isLessThanOrEqualTo(server.usage(resource).limit());
            }
            softly.assertThat(cipherHigh).isPositive();
        });
    }

    private static void requireSaturated(final int delivered, final RequestHandle stuck) {
        if (delivered >= SENT + 1) {
            throw new AssertionError("A paused peer must not receive every queued request");
        }
        if (stuck.result().isDone()) {
            throw new AssertionError("The selected saturated request must still be pending before cancellation");
        }
    }

    private static void awaitStable(final List<AppTypes.Inbound> held) throws InterruptedException {
        int last = -1;
        int stableRounds = 0;
        final long limit = System.nanoTime() + 20_000_000_000L;
        while (stableRounds < 30) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("전달 수가 안정되지 않았다");
            }
            Thread.sleep(20);
            final int now = held.size();
            stableRounds = now == last ? stableRounds + 1 : 0;
            last = now;
        }
    }
}
