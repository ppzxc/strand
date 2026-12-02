package io.github.ppzxc.strand.nio;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@NullMarked
class RealOutputReferenceTest {
    private static final byte[] BIG = new byte[900 * 1024];

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification =
                    "Each parameterized test assigns this rig before helper use; SpotBugs does not model JUnit's per-test lifecycle.")
    @PolicyException(
            rule = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            reason =
                    "Each parameterized test assigns this rig before helper use; JUnit-created test instances are not initialized through constructors.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private @Nullable RealRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aCancelledRequestKeepsItsBytesReservedWhileItsFrameIsPartiallyWrittenAndReturnsThemOnceTheFrameIsOut(
            final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        rig.relay().pause();
        final long stallsBefore = rig.client().recording().stallCount();
        final RequestHandle big = rig.client().connection().request(Request.of(AppFixture.TYPE, BIG));
        RealRig.awaitTrue(() -> rig.client().recording().stallCount() >= (stallsBefore + 1));

        big.cancel();
        RealRig.awaitTrue(() -> big.result().isDone());

        softly.assertThat(big.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(rig.client()
                        .connection()
                        .resourceUsage(Resource.OUTGOING_REQUESTS)
                        .current())
                .isZero();
        softly.assertThat(rig.client()
                        .connection()
                        .resourceUsage(Resource.OUTGOING_BYTES)
                        .highWater())
                .isEqualTo(BIG.length);

        rig.relay().resume();
        RealRig.awaitTrue(() ->
                rig.client().connection().resourceUsage(Resource.OUTGOING_BYTES).current() == 0);

        softly.assertThat(rig.client()
                        .connection()
                        .resourceUsage(Resource.OUTGOING_REQUESTS)
                        .current())
                .isZero();
        softly.assertThat(rig.client()
                        .connection()
                        .resourceUsage(Resource.OUTGOING_BYTES)
                        .highWater())
                .isEqualTo(BIG.length);
        softly.assertAll();
    }
}
