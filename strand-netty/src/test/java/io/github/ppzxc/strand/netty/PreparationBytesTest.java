package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class PreparationBytesTest {

    private static ResourceLimits limits() {
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(2, 100)
                        .incomingRequests(2, 100)
                        .responseBytes(100)
                        .handlerTasks(2)
                        .observations(2)
                        .preparationBytes(10)
                        .progressBytes(1000, 1000, 1000, 1000, 1000, 1000)
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(2)
                        .totalConnections(2)
                        .preparationTasks(2, 2, 2)
                        .outgoingRequests(2, 1000)
                        .incomingRequests(2, 1000)
                        .responseBytes(1000)
                        .handlerTasks(2)
                        .observations(2)
                        .preparationBytes(1000)
                        .progressBytes(10_000, 10_000, 10_000, 10_000, 10_000, 10_000)
                        .build())
                .build();
    }

    @Test
    void reservesOnlyWhatFitsAndReturnsEverythingExactlyOnce() {
        final OwnerBudgets owner = new OwnerBudgets(limits());
        final ConnectionBudgets budgets = owner.newConnection(limits());
        final PreparationBytes bytes = new PreparationBytes(budgets);

        assertSoftly(softly -> {
            softly.assertThat(bytes.tryReserve(8)).isTrue();
            softly.assertThat(bytes.tryReserve(8)).isFalse();
            bytes.release(0);
            softly.assertThat(owner.usage(Resource.PREPARATION_BYTES).current()).isEqualTo(8);
            bytes.releaseAll();
            bytes.releaseAll();
            softly.assertThat(owner.usage(Resource.PREPARATION_BYTES).current()).isZero();
        });
    }
}
