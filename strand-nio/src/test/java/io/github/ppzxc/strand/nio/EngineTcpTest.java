package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class EngineTcpTest {
    private static final byte[] SMALL = new byte[10];

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification =
                    "Each test assigns this rig before helper use; SpotBugs does not model JUnit's per-test lifecycle.")
    @PolicyException(
            rule = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            reason =
                    "Each test assigns this rig before helper use; JUnit-created test instances are not initialized through constructors.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private @Nullable RealRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    private RequestHandle sendHeldRequest()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle handle = rig.client().connection().request(Request.of(AppFixture.TYPE, SMALL));
        final IncomingRequest request = rig.server().received().poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("서버 핸들러가 요청을 받았다").isNotNull();
        return handle;
    }

    @Test
    void whenThePeerEndsTheConnectionPendingRequestsEndAndTheNoticeCarriesTheEndOfStream()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(false);
        final RequestHandle pending = sendHeldRequest();

        rig.relay().killConnections();

        final CloseNotice notice =
                rig.fixture().result(rig.client().connection().closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        final boolean done = pending.result().isDone();
        softly.assertThat(done).isTrue();
        if (done) {
            softly.assertThat(pending.result().resultNow().status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(pending.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        }
        softly.assertAll();
    }

    @Test
    void whenThePeerResetsTheConnectionPendingRequestsEndAndTheNoticeCarriesTheIoError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(false);
        final RequestHandle pending = sendHeldRequest();

        rig.relay().resetConnections();

        final CloseNotice notice =
                rig.fixture().result(rig.client().connection().closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isNotInstanceOf(EOFException.class);
        final boolean done = pending.result().isDone();
        softly.assertThat(done).isTrue();
        if (done) {
            softly.assertThat(pending.result().resultNow().status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(pending.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        }
        softly.assertAll();
    }

    @Test
    void immediateCloseEndsEvenWhileAWriteIsBlockedByAPeerThatDoesNotRead()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(false);
        rig.relay().pause();
        final List<RequestHandle> handles = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            handles.add(rig.client().connection().request(Request.of(AppFixture.TYPE, new byte[60_000])));
        }

        RealRig.awaitTrue(() -> rig.client().recording().stallCount() >= 1);

        rig.client().connection().abort();

        final CloseNotice notice =
                rig.fixture().result(rig.client().connection().closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).isEmpty();
        for (final RequestHandle handle : handles) {
            softly.assertThat(rig.fixture().result(handle.result()).status()).isEqualTo(Status.UNAVAILABLE);
        }
        softly.assertAll();
    }
}
