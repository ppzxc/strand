package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class CancelCommand implements EngineCommand {
    private final OutgoingEntry entry;

    CancelCommand(final OutgoingEntry entry) {
        this.entry = entry;
    }

    @Override
    public void execute(final EnginePrep.LoopEvents loop) {
        loop.endpoint().cancelRequest(entry.ticket);
    }

    @Override
    public void abandon() {
        // Abandoning a queued cancellation owns no resource.
    }
}
