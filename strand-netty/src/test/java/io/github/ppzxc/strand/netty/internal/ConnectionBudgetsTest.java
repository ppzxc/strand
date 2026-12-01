package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ConnectionBudgetsTest {

    static ResourceLimits limits(final long connectionCount, final long ownerCount) {
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(connectionCount, 100)
                        .incomingRequests(connectionCount, 100)
                        .responseBytes(100)
                        .handlerTasks(connectionCount)
                        .observations(connectionCount)
                        .preparationBytes(100)
                        .progressBytes(1000, 1000, 1000, 1000, 1000, 1000)
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(ownerCount)
                        .totalConnections(ownerCount)
                        .preparationTasks(ownerCount, ownerCount, ownerCount)
                        .outgoingRequests(ownerCount, 1000)
                        .incomingRequests(ownerCount, 1000)
                        .responseBytes(1000)
                        .handlerTasks(ownerCount)
                        .observations(ownerCount)
                        .preparationBytes(1000)
                        .progressBytes(10_000, 10_000, 10_000, 10_000, 10_000, 10_000)
                        .build())
                .build();
    }

    @Test
    void reservesInBothScopesAndReleasesBoth() {
        final SoftAssertions softly = new SoftAssertions();

        final OwnerBudgets owner = new OwnerBudgets(limits(2, 3));
        final ConnectionBudgets connection = owner.newConnection(limits(2, 3));

        softly.assertThat(connection.tryReserve(Resource.OUTGOING_REQUESTS, 1)).isTrue();

        softly.assertThat(connection.usage(Resource.OUTGOING_REQUESTS).current())
                .isEqualTo(1);
        softly.assertThat(owner.usage(Resource.OUTGOING_REQUESTS).current()).isEqualTo(1);
        connection.release(Resource.OUTGOING_REQUESTS, 1);
        softly.assertThat(connection.usage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        softly.assertThat(owner.usage(Resource.OUTGOING_REQUESTS).current()).isZero();
        softly.assertAll();
    }

    @Test
    void connectionScopeRejectionLeavesTheOwnerUntouched() {
        final SoftAssertions softly = new SoftAssertions();

        final OwnerBudgets owner = new OwnerBudgets(limits(1, 3));
        final ConnectionBudgets connection = owner.newConnection(limits(1, 3));
        connection.tryReserve(Resource.HANDLER_TASKS, 1);

        softly.assertThat(connection.tryReserve(Resource.HANDLER_TASKS, 1)).isFalse();

        softly.assertThat(owner.usage(Resource.HANDLER_TASKS).current()).isEqualTo(1);
        softly.assertThat(connection.usage(Resource.HANDLER_TASKS).rejections()).isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void ownerScopeRejectionReturnsTheConnectionShare() {
        final SoftAssertions softly = new SoftAssertions();

        final OwnerBudgets owner = new OwnerBudgets(limits(2, 1));
        final ConnectionBudgets first = owner.newConnection(limits(2, 1));
        final ConnectionBudgets second = owner.newConnection(limits(2, 1));
        first.tryReserve(Resource.HANDLER_TASKS, 1);

        softly.assertThat(second.tryReserve(Resource.HANDLER_TASKS, 1)).isFalse();

        softly.assertThat(second.usage(Resource.HANDLER_TASKS).current()).isZero();
        softly.assertThat(owner.usage(Resource.HANDLER_TASKS).rejections()).isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void ownerOnlyResourcesAreReservedOnTheOwner() {
        final SoftAssertions softly = new SoftAssertions();

        final OwnerBudgets owner = new OwnerBudgets(limits(1, 1));

        softly.assertThat(owner.tryReserve(Resource.PREPARING_CONNECTIONS, 1)).isTrue();
        softly.assertThat(owner.tryReserve(Resource.PREPARING_CONNECTIONS, 1)).isFalse();
        owner.release(Resource.PREPARING_CONNECTIONS, 1);
        softly.assertThat(owner.tryReserve(Resource.PREPARING_CONNECTIONS, 1)).isTrue();
        softly.assertAll();
    }

    @Test
    void ownerOnlyReservationsCanBeManagedThroughConnectionBudgets() {
        final SoftAssertions softly = new SoftAssertions();

        final OwnerBudgets owner = new OwnerBudgets(limits(1, 1));
        final ConnectionBudgets connection = owner.newConnection(limits(1, 1));

        softly.assertThat(connection.tryReserveOwner(Resource.FACTORY_TASKS, 1)).isTrue();
        softly.assertThat(owner.usage(Resource.FACTORY_TASKS).current()).isEqualTo(1);

        connection.releaseOwner(Resource.FACTORY_TASKS, 1);

        softly.assertThat(owner.usage(Resource.FACTORY_TASKS).current()).isZero();
        softly.assertAll();
    }

    @Test
    void observationBudgetsAreSharedWithTheResultObservationApi() {
        final SoftAssertions softly = new SoftAssertions();

        final OwnerBudgets owner = new OwnerBudgets(limits(2, 3));
        final ConnectionBudgets connection = owner.newConnection(limits(2, 3));

        softly.assertThat(connection.observationBudget().usage().limit()).isEqualTo(2);
        softly.assertThat(owner.observationBudget().usage().limit()).isEqualTo(3);
        softly.assertThat(connection.usage(Resource.OBSERVATIONS).limit()).isEqualTo(2);
        softly.assertThat(owner.usage(Resource.OBSERVATIONS).limit()).isEqualTo(3);
        softly.assertAll();
    }

    @Test
    void resourcesOutsideTheScopeAreRejectedAsProgrammingErrors() {
        final SoftAssertions softly = new SoftAssertions();

        final OwnerBudgets owner = new OwnerBudgets(limits(2, 3));
        final ConnectionBudgets connection = owner.newConnection(limits(2, 3));

        softly.assertThatThrownBy(() -> owner.tryReserve(Resource.PEER_FRAME_SIZE, 1))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> connection.usage(Resource.PREPARING_CONNECTIONS))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> connection.tryReserve(Resource.TOTAL_CONNECTIONS, 1))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertAll();
    }
}
