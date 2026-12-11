package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class BlockedWriteUnresponsiveTest {

    private static final long UNRESPONSIVE = 6;

    private static final int PAYLOAD_BYTES = 1_000_000;

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void aConnectionBlockedWritingToAPeerThatStoppedReadingEndsAsUnresponsive(final RigKind kind) throws IOException {

        final LimitSpec spec =
                frameSized(new LimitSpec().perConnection(40).owner(40).bodyBytes(1L << 27, 1L << 28));
        final CloseNotice notice = run(kind, spec, new AppRig.ClientSetup(), 40);
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
            softly.assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void aConnectionThatStoppedReadingAtTheWriteQueueLimitEndsAsUnresponsive(final RigKind kind) throws IOException {

        final LimitSpec spec =
                frameSized(new LimitSpec().perConnection(100).owner(100).bodyBytes(1L << 27, 1L << 28));
        final CloseNotice notice = run(kind, spec, new AppRig.ClientSetup().writeQueueBytes(16_384), 100);
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
            softly.assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE);
        });
    }

    @CanIgnoreReturnValue
    private static LimitSpec frameSized(final LimitSpec spec) {
        spec.maxFrameSize = 1_048_576;
        return spec;
    }

    private CloseNotice run(
            final RigKind kind, final LimitSpec spec, final AppRig.ClientSetup clientSetup, final int requests)
            throws IOException {
        final AppRig rig = closeables.track(kind.open(spec));
        final AppTypes.Server server = rig.server();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(listener::close);
        final PausableRelay relay = closeables.track(new PausableRelay(listener.address()));
        final AppTypes.Client client =
                rig.client(clientSetup.liveness(Duration.ofMillis(300), Duration.ofMillis(1000)));
        final AppTypes.Connection connection = AppWait.get(client.connect(relay.address()));
        closeables.track(connection::abort);

        relay.pauseClientToServer();
        final List<RequestHandle> handles = new ArrayList<>();
        final byte[] payload = new byte[PAYLOAD_BYTES];
        for (int i = 0; i < requests; i++) {
            handles.add(connection.request(Request.of(TYPE, payload), RequestOptions.noDeadline()));
        }

        awaitTrue(() -> connection.closed().isDone());
        final CloseNotice notice = rig.result(connection.closed());
        assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        for (final RequestHandle handle : handles) {
            final RequestResult result = rig.result(handle.result());
            assertThat(result.certainty()).isNotEqualTo(Certainty.RESPONSE);
        }
        return notice;
    }
}
