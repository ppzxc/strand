package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
    private RealRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aCancelledRequestKeepsItsBytesReservedWhileItsFrameIsPartiallyWrittenAndReturnsThemOnceTheFrameIsOut(
            final boolean tls) throws Exception {
        rig = new RealRig(tls);
        rig.relay.pause();
        final long stallsBefore = rig.recording.stalls.get();
        final RequestHandle big = rig.connection.request(Request.of(AppFixture.TYPE, BIG));
        rig.awaitStalls(stallsBefore + 1);

        big.cancel();
        RealRig.awaitTrue(() -> big.result().isDone());

        assertThat(big.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        assertThat(rig.used(Resource.OUTGOING_REQUESTS)).isZero();
        assertThat(rig.used(Resource.OUTGOING_BYTES)).isEqualTo(BIG.length);

        rig.relay.resume();
        RealRig.awaitTrue(() -> rig.used(Resource.OUTGOING_BYTES) == 0);

        assertThat(rig.used(Resource.OUTGOING_REQUESTS)).isZero();
        assertThat(rig.connection.resourceUsage(Resource.OUTGOING_BYTES).highWater())
                .isEqualTo(BIG.length);
    }
}
