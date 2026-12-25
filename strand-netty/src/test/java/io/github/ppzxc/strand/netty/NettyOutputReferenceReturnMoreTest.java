package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NettyOutputReferenceReturnMoreTest {
    @Test
    void responseBytesStayReservedWhenAPingAckOvertakesAResponseWithNoByteWritten()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyEngineRig serverRig = NettyEngineRig.server(
                request -> request.respond(Status.OK, NettyOutputReferenceReturnSupport.BODY),
                new NettyEngineRig.Tuning())) {
            serverRig.testChannel().capacity(0);
            final long written = serverRig.testChannel().written();
            serverRig.peer().request(new byte[] {1});
            serverRig.loop().awaitStalls(1);

            serverRig.loop().inject(serverRig.peer().ping(new byte[8]));

            softly.assertThat(serverRig.testChannel().written()).isEqualTo(written);
            softly.assertThat(serverRig.local().used(Resource.RESPONSE_BYTES))
                    .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);
            softly.assertThat(serverRig.local().ownerUsage(Resource.RESPONSE_BYTES))
                    .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);

            serverRig.testChannel().capacity(Long.MAX_VALUE);
            NettyRigSupport.awaitTrue(() -> serverRig.local().used(Resource.RESPONSE_BYTES) == 0);

            softly.assertThat(serverRig.local().ownerUsage(Resource.RESPONSE_BYTES))
                    .isZero();
        }
        softly.assertAll();
    }

    @Test
    void cancellingTheSelectedRequestWithNoByteWrittenReturnsItsBytesWhileAnotherFrameStillWaits()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        try (NettyRig clientRig = NettyRig.client()) {
            final NettyRigSetup setup = clientRig.setup();
            clientRig.channel().setCapacity(0);
            final long stalls = clientRig.channel().stallCount();
            final RequestHandle selected =
                    setup.request(Request.of(NettyRig.TYPE, NettyOutputReferenceReturnSupport.BODY));
            NettyRigSupport.awaitTrue(() -> clientRig.channel().stallCount() > stalls);
            final RequestHandle waiting =
                    setup.request(Request.of(NettyRig.TYPE, NettyOutputReferenceReturnSupport.BODY));

            selected.cancel();
            final RequestResult cancelled = setup.result(selected.result());
            clientRig.loop().settleLoop();

            softly.assertThat(cancelled.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(waiting.result().isDone()).isFalse();
            softly.assertThat(clientRig.local().used(Resource.OUTGOING_BYTES))
                    .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);
            softly.assertThat(setup.ownerUsed(Resource.OUTGOING_BYTES))
                    .isEqualTo(NettyOutputReferenceReturnSupport.BODY.length);
        }
        softly.assertAll();
    }
}
