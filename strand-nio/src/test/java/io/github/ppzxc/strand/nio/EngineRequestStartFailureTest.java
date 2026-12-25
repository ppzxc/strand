package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EngineRequestStartFailureTest extends EngineConnectionEndFixture {
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void anErrorAnywhereInTheStepThatStartsARequestStillGivesItAResult(final int failingClockRead)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final OutOfMemoryError outOfMemory = new OutOfMemoryError("Java heap space");
        rig = EngineRigFactory.client(tuning());

        rig.controls().clockControl().failRead(failingClockRead, outOfMemory);
        final RequestHandle pending = send();

        softly.assertThat(notice().cause()).containsSame(outOfMemory);
        expectOutcome(pending, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(rig.controls().connectionControl().ownerUsed(Resource.OUTGOING_REQUESTS))
                .isZero();
        softly.assertThat(rig.controls().connectionControl().ownerUsed(Resource.OUTGOING_BYTES))
                .isZero();
        softly.assertAll();
    }
}
