package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class BudgetTest {

    @Test
    void acquiresUpToTheLimitAndCountsRejections() {
        final SoftAssertions softly = new SoftAssertions();

        final Budget budget = new Budget(Resource.OUTGOING_BYTES, 10);

        softly.assertThat(budget.tryAcquire(6)).isTrue();
        softly.assertThat(budget.tryAcquire(4)).isTrue();
        softly.assertThat(budget.tryAcquire(1)).isFalse();
        softly.assertThat(budget.tryAcquire(1)).isFalse();

        final ResourceUsage usage = budget.usage();
        softly.assertThat(usage.limit()).isEqualTo(10);
        softly.assertThat(usage.current()).isEqualTo(10);
        softly.assertThat(usage.highWater()).isEqualTo(10);
        softly.assertThat(usage.rejections()).isEqualTo(2);
        softly.assertAll();
    }

    @Test
    void releaseFreesSpaceAndKeepsHighWater() {
        final SoftAssertions softly = new SoftAssertions();

        final Budget budget = new Budget(Resource.OUTGOING_REQUESTS, 3);
        budget.tryAcquire(3);

        budget.release(2);

        softly.assertThat(budget.usage().current()).isEqualTo(1);
        softly.assertThat(budget.usage().highWater()).isEqualTo(3);
        softly.assertThat(budget.tryAcquire(2)).isTrue();
        softly.assertAll();
    }

    @Test
    void zeroAmountAlwaysFitsAndLeavesNoTrace() {
        final SoftAssertions softly = new SoftAssertions();

        final Budget budget = new Budget(Resource.RESPONSE_BYTES, 1);
        budget.tryAcquire(1);

        softly.assertThat(budget.tryAcquire(0)).isTrue();
        softly.assertThat(budget.usage().rejections()).isZero();
        softly.assertAll();
    }

    @Test
    void amountLargerThanTheLimitIsRejectedWithoutOverflow() {
        final SoftAssertions softly = new SoftAssertions();

        final Budget budget = new Budget(Resource.OUTGOING_BYTES, Long.MAX_VALUE);
        budget.tryAcquire(Long.MAX_VALUE - 1);

        softly.assertThat(budget.tryAcquire(Long.MAX_VALUE)).isFalse();
        softly.assertThat(budget.usage().current()).isEqualTo(Long.MAX_VALUE - 1);
        softly.assertAll();
    }

    @Test
    void releasingMoreThanHeldIsABug() {
        final Budget budget = new Budget(Resource.HANDLER_TASKS, 2);
        budget.tryAcquire(1);

        assertThatThrownBy(() -> budget.release(2)).isInstanceOf(IllegalStateException.class);
        assertThat(budget.usage().current()).isEqualTo(1);
    }

    @Test
    void negativeAmountsAreRejected() {
        final SoftAssertions softly = new SoftAssertions();

        final Budget budget = new Budget(Resource.HANDLER_TASKS, 2);

        softly.assertThatThrownBy(() -> budget.tryAcquire(-1)).isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> budget.release(-1)).isInstanceOf(IllegalArgumentException.class);
        softly.assertAll();
    }

    @Test
    void nonPositiveLimitIsRejected() {
        assertThatThrownBy(() -> new Budget(Resource.HANDLER_TASKS, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
