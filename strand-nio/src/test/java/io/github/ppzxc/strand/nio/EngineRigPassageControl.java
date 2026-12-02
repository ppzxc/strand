package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test creates focused controls for the NIO in-memory passage at the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigPassageControl {
    private final EngineRigPassageWriteControl writeControl;
    private final EngineRigPassageStateControl stateControl;

    EngineRigPassageControl(final InMemoryPassage passage) {
        this.writeControl = new EngineRigPassageWriteControl(passage);
        this.stateControl = new EngineRigPassageStateControl(passage);
    }

    EngineRigPassageWriteControl writes() {
        return writeControl;
    }

    EngineRigPassageStateControl state() {
        return stateControl;
    }
}
