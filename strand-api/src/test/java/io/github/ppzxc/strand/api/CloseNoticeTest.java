package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Callable;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class CloseNoticeTest {
    @Test
    void distinguishesErrorCloseFromTransportDisconnect() {
        final IllegalStateException cause = new IllegalStateException("transport");
        final CloseNotice notice = CloseNotice.disconnected(cause);
        final CloseNotice error = CloseNotice.errorClose(1, CloseNotice.Sender.PEER, null);
        assertThat(new Object[] {
                    notice.kind(),
                    notice.sender().isPresent(),
                    notice.cause().get(),
                    error.kind(),
                    error.errorCode(),
                    error.sender().get()
                })
                .containsExactly(
                        CloseNotice.Kind.DISCONNECTED,
                        false,
                        cause,
                        CloseNotice.Kind.ERROR_CLOSE,
                        1L,
                        CloseNotice.Sender.PEER);
    }

    @Test
    void carriesTheReasonOfThePeerCloseAndKeepsTheOtherValues() {
        final SoftAssertions softly = new SoftAssertions();
        final IllegalStateException cause = new IllegalStateException("transport");
        final CloseNotice error = CloseNotice.errorClose(5, CloseNotice.Sender.PEER, cause);
        final CloseNotice explained = error.withReason("quota");

        softly.assertThat(error.reason()).isEmpty();
        softly.assertThat(explained.reason()).contains("quota");
        softly.assertThat(explained.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(explained.errorCode()).isEqualTo(5);
        softly.assertThat(explained.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(explained.cause()).contains(cause);
        softly.assertThat(explained.withReason("").reason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void onlyACloseSentByThePeerTakesAReason() {
        final SoftAssertions softly = new SoftAssertions();
        final Callable<CloseNotice> local =
                () -> CloseNotice.close(CloseNotice.Sender.LOCAL).withReason("mine");
        final Callable<CloseNotice> disconnected =
                () -> CloseNotice.disconnected(null).withReason("none");

        softly.assertThatThrownBy(local::call).isInstanceOf(IllegalStateException.class);
        softly.assertThatThrownBy(disconnected::call).isInstanceOf(IllegalStateException.class);
        softly.assertAll();
    }
}
