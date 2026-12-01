package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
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
}
