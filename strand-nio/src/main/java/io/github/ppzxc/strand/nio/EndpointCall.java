package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

/** Applies one endpoint mutation on the owner thread. */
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
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason = "Abandoning an endpoint call owns no resource and performs no callback.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void abandon() {}
}
