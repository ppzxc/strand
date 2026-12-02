package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.ResultCompletion;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class IncomingStateTest {

    @Test
    void countReturnCanBeClaimedOnlyOnce() {
        final IncomingState state = state();
        assertThat(new boolean[] {state.claimCountReturn(), state.claimCountReturn()})
                .containsExactly(true, false);
    }

    @Test
    void byteReturnCanBeClaimedOnlyOnceAfterHandlerSettles() {
        final IncomingState state = state();
        state.claimCountReturn();
        state.handlerSettled();
        assertThat(new boolean[] {state.claimBytesReturn(), state.claimBytesReturn()})
                .containsExactly(true, false);
    }

    private static IncomingState state() {
        final ResultCompletion<RequestEnd> ended =
                new ResultCompletion<>(Runnable::run, new ObservationBudget(1), new ObservationBudget(1));
        return new IncomingState(1, 1, ended);
    }
}
