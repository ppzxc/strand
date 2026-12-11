package io.github.ppzxc.strand.test.conformance;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class StepSpec {

    private final StepKind kind;

    private StepSpec(final StepKind kind) {
        this.kind = kind;
    }

    static StepSpec define(
            final String name, final Shape shape, final BiConsumer<EndpointDriver, JsonObject> execution) {
        return register(name, shape, (driver, step, requestTickets) -> execution.accept(driver, step));
    }

    static StepSpec register(final String name, final Shape shape, final StepKind.StepExecution execution) {
        final StepKind registered = new StepKind(name, shape, execution);
        if (StepKind.REGISTRY.put(name, registered) != null) {
            throw new IllegalStateException("단계 종류 정의가 겹친다: " + name);
        }
        return new StepSpec(registered);
    }

    @CanIgnoreReturnValue
    @SuppressWarnings("PMD.LawOfDemeter")
    StepSpec inbound(final StepKind.Inbound value) {
        kind.inboundKind = value;
        return this;
    }

    @CanIgnoreReturnValue
    StepSpec timeAdvancing() {
        kind.advancesTimeFlag = true;
        return this;
    }

    @CanIgnoreReturnValue
    StepSpec connectionEnding() {
        kind.connectionEnds = true;
        return this;
    }

    @CanIgnoreReturnValue
    StepSpec pingSending() {
        kind.sendsPingFlag = true;
        return this;
    }

    @CanIgnoreReturnValue
    StepSpec credentialNotification() {
        kind.credentialNotice = true;
        return this;
    }

    @CanIgnoreReturnValue
    StepSpec onlyOnTransport(final String transport) {
        kind.requiredTransport = transport;
        return this;
    }

    @CanIgnoreReturnValue
    @SuppressWarnings("PMD.LawOfDemeter")
    StepSpec unsupportedParts(final Function<JsonObject, List<String>> value) {
        kind.unsupportedCheck = value;
        return this;
    }
}
