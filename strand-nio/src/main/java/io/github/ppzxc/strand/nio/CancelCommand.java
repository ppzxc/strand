package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

/** Cancels one queued outgoing request on the owner thread. */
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
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason = "Abandoning a queued cancellation owns no resource.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void abandon() {}
}
