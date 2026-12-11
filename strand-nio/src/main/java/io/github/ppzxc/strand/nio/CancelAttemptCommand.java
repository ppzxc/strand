package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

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
    public void abandon() {
        // Connection teardown already owns cancellation cleanup for an abandoned command.
    }
}
