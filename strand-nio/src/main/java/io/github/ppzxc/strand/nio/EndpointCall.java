package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.core.internal.Endpoint;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class EndpointCall implements EngineCommand {
    private final Consumer<Endpoint> call;

    EndpointCall(final Consumer<Endpoint> call) {
        this.call = call;
    }

    @Override
    public void execute(final EnginePrep.LoopEvents loop) {
        call.accept(loop.endpoint());
    }

    @Override
    public void abandon() {
        // Abandoning an endpoint call owns no resource and performs no callback.
    }
}
