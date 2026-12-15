package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RequestEndTest {
    @Test
    void distinguishesPeerResetFromConnectionEndAndAcceptance() {
        final RequestEnd reset = RequestEnd.peerReset(4);
        assertThat(new Object[] {
                    reset.isPeerReset(),
                    reset.errorCode().getAsLong(),
                    reset.isConnectionEnd(),
                    RequestEnd.connectionEnd().isConnectionEnd(),
                    RequestEnd.responseAccepted().isResponseAccepted(),
                    RequestEnd.responseAccepted().errorCode().isPresent()
                })
                .containsExactly(true, 4L, false, true, true, false);
    }
}
