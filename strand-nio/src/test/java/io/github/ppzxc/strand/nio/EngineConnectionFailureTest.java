package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EngineConnectionFailureTest extends EngineConnectionEndFixture {
    @Test
    void aReadFailureIsCarriedInTheNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        faulty.failReads();
        rig.controls().passageControl().state().wakeup();

        final CloseNotice notice = notice();

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).containsSame(faulty.readFailure);
        softly.assertAll();
    }

    @Test
    void aWriteFailureIsCarriedInTheNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        rig.controls().passageControl().writes().failWrites();

        send();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(IOException.class);
        softly.assertAll();
    }

    @Test
    void aReadFailureAfterClosedIsNotANewNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        faulty.failAfterClose();

        rig.controls().connectionControl().close();
        rig.controls().driver().settle();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aWriteFailureRightAfterClosedIsNeitherInTheNoticeNorANewOne()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());

        rig.controls().passageControl().writes().failWrites();

        rig.controls().peerWire().close(0);
        rig.controls().peerWire().pump();

        final CloseNotice notice = noticeAfterAdvancing();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }
}
