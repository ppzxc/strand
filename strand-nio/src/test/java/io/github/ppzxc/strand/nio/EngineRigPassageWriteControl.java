package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally controls NIO in-memory passage writes at the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigPassageWriteControl {
    private final InMemoryPassage passage;

    EngineRigPassageWriteControl(final InMemoryPassage passage) {
        this.passage = passage;
    }

    void writeCapacity(final long bytes) {
        passage.writeCapacity(bytes);
    }

    int writtenByteCount() {
        return passage.writtenBytes().length;
    }

    List<byte[]> written() {
        return passage.written();
    }

    byte[] writtenBytes() {
        return passage.writtenBytes();
    }

    void addWriteCapacity(final long bytes) {
        passage.addWriteCapacity(bytes);
    }

    void failWrites() {
        passage.failWrites();
    }

    void inject(final byte[] input) {
        passage.inject(input);
    }
}
