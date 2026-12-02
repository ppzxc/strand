package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

/** Asks the owner loop to cancel preparation. */
@NullMarked
final class CancelAttemptCommand implements EngineCommand {
    private final boolean live;

    CancelAttemptCommand() {
        this.live = true;
    }

    @Override
    public void execute(final EnginePrep.LoopEvents loop) {
        if (live) {
            loop.cancelAttempt();
        }
    }

    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason = "Connection teardown already owns cancellation cleanup for an abandoned command.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void abandon() {}
}
