package io.github.ppzxc.strand.nio;

final class EngineRigGateControl {
    private final EngineRigGatedPassage gate;

    EngineRigGateControl(final EngineRigGatedPassage gate) {
        this.gate = gate;
    }

    void close() throws InterruptedException {
        gate.closeGate();
    }

    void open() {
        gate.openGate();
    }
}
