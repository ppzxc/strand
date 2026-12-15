package io.github.ppzxc.strand.nio;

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
    public void abandon() {}
}
