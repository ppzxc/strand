package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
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
