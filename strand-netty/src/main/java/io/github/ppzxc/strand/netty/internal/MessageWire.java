package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import org.jspecify.annotations.Nullable;

public interface MessageWire extends WireSession {
    void feed(byte[] bytes) throws IOException;

    boolean established();

    boolean hasMessages();

    @Nullable
    WireMessage pollMessage();

    boolean isInputEnded();

    byte[] pollWire();

    boolean wirePending();

    void sendMessage(byte[] bytes) throws IOException;
}
