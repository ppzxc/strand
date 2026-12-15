package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.InMemoryPassage;

@SuppressWarnings("PMD.LoosePackageCoupling")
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
