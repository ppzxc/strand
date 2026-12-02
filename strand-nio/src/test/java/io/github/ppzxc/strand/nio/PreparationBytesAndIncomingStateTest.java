package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class PreparationBytesAndIncomingStateTest {
    @Test
    void releasingEverythingTwiceReturnsTheReservationOnlyOnce() {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
            final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
            final PreparationBytes bytes = new PreparationBytes(budgets);
            softly.assertThat(bytes.tryReserve(10)).isTrue();

            bytes.releaseAll();
            bytes.releaseAll();

            softly.assertThat(owner.current(Resource.PREPARATION_BYTES)).isZero();
            softly.assertAll();
        }
    }

    @Test
    void theCountReturnIsClaimedOnlyOnce() {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final IncomingState state = new IncomingState(
                    1,
                    10,
                    new ResultCompletion<>(fixture.executor, new ObservationBudget(1), new ObservationBudget(1)));

            softly.assertThat(state.claimCountReturn()).isTrue();
            softly.assertThat(state.claimCountReturn()).isFalse();
            softly.assertAll();
        }
    }

    @Test
    void theBytesReturnWaitsForBothTheRequestEndAndTheHandlerAndIsClaimedOnlyOnce() {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final IncomingState state = new IncomingState(
                    1,
                    10,
                    new ResultCompletion<>(fixture.executor, new ObservationBudget(1), new ObservationBudget(1)));

            state.handlerSettled();
            softly.assertThat(state.claimBytesReturn()).isFalse();

            softly.assertThat(state.claimCountReturn()).isTrue();
            softly.assertThat(state.claimBytesReturn()).isTrue();
            softly.assertThat(state.claimBytesReturn()).isFalse();
            softly.assertAll();
        }
    }

    @Test
    void theBytesReturnWaitsForTheHandlerEvenAfterTheRequestEnded() {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final IncomingState state = new IncomingState(
                    1,
                    10,
                    new ResultCompletion<>(fixture.executor, new ObservationBudget(1), new ObservationBudget(1)));
            softly.assertThat(state.claimCountReturn()).isTrue();

            softly.assertThat(state.claimBytesReturn()).isFalse();
            softly.assertAll();
        }
    }
}
