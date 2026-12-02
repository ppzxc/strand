package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.Passage;
import org.jspecify.annotations.NullMarked;

/** Passage used until the owner thread stores the real transport. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "The not-opened stand-in implements the internal passage contract before a transport exists.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class NotOpenedPassage implements Passage {
    static final NotOpenedPassage INSTANCE = new NotOpenedPassage();

    private NotOpenedPassage() {
        // The single instance stands in for a passage that has not been opened.
    }

    @Override
    public Inbound await(long timeoutMs, boolean waitForRead, boolean waitForWrite) {
        return Inbound.none();
    }

    @Override
    public int writeBytes(byte[] bytes, int offset, int length) {
        return 0;
    }

    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason = "The not-opened passage has no transport to wake.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void wakeup() {}

    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason = "The not-opened passage owns no resource to close.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void close() {}
}
