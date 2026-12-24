package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NettyEngineTcpTest {
    private static final byte[] SMALL = new byte[10];

    private @Nullable NettyRealRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    private RequestHandle sendHeldRequest() throws InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle handle = Objects.requireNonNull(rig).local().request(Request.of(AppFixture.TYPE, SMALL));
        final IncomingRequest request =
                Objects.requireNonNull(rig).server().pollReceived(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("서버 핸들러가 요청을 받았다").isNotNull();
        return handle;
    }

    @Test
    void whenThePeerEndsTheConnectionPendingRequestsEndAndTheNoticeCarriesTheEndOfStream()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(false);
        final RequestHandle pending = sendHeldRequest();

        rig.relay().killConnections();

        final CloseNotice notice = rig.local().closeNotice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        softly.assertThat(rig.local().result(pending.result()).status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(rig.local().result(pending.result()).certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void whenThePeerResetsTheConnectionPendingRequestsEndAndTheNoticeCarriesTheIoError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(false);
        final RequestHandle pending = sendHeldRequest();

        rig.relay().resetConnections();

        final CloseNotice notice = rig.local().closeNotice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isNotInstanceOf(EOFException.class);
        softly.assertThat(rig.local().result(pending.result()).status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(rig.local().result(pending.result()).certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void immediateCloseEndsEvenWhileAWriteIsBlockedByAPeerThatDoesNotRead()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(false);
        rig.relay().pause();
        final List<RequestHandle> handles = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            handles.add(rig.local().request(Request.of(AppFixture.TYPE, new byte[60_000])));
        }
        rig.awaitStalls(1);

        rig.local().abortConnection();

        final CloseNotice notice = rig.local().closeNotice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).isEmpty();
        for (final RequestHandle handle : handles) {
            softly.assertThat(rig.local().result(handle.result()).status()).isEqualTo(Status.UNAVAILABLE);
        }
        softly.assertAll();
    }
}
