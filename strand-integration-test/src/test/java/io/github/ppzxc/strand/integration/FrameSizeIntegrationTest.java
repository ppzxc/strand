package io.github.ppzxc.strand.integration;

import static io.github.ppzxc.strand.integration.Fixtures.APPLICATION_TYPE;
import static io.github.ppzxc.strand.integration.Fixtures.PING_TYPE;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import java.time.Duration;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@NullMarked
@ExtendWith(PassageObservation.class)
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Frame-size assertions read ControlledPassage from nio.internal to see write order.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class FrameSizeIntegrationTest {

    private static final int PAYLOAD_SIZE = 60_000;

    private static final Duration PING_INTERVAL = Duration.ofMillis(1500);

    @Test
    @DisplayName("[nio 전용] 큰 요청 뒤에 낸 PING이 아직 쓰지 않은 요청보다 먼저 나간다 (규격 3.6)")
    void pingIssuedBehindLargeRequestIsWrittenFirst() throws InterruptedException {
        final Transport transport = Transport.NIO;
        try (TcpServer server = TcpServer.start(transport);
                WirePeer client = WirePeer.connect(transport, server.port(), null, PING_INTERVAL)) {
            final WirePeer serverSide = server.awaitPeer();
            final ControlledPassage passage = client.passage();
            final SoftAssertions softly = new SoftAssertions();
            passage.holdWakeups();
            final int writtenBefore = passage.writtenFrameTypes().size();

            client.request(APPLICATION_TYPE, new byte[PAYLOAD_SIZE]);

            Fixtures.awaitUntil(
                    () -> passage.writtenFrameTypes().size() >= writtenBefore + 2,
                    "PING과 요청 프레임이 통로에 쓰이지 않았다: " + passage.writtenFrameTypes());
            passage.release();

            final TransportWire.Incoming received =
                    WirePeerEvents.observe(serverSide).awaitRequest();
            softly.assertThat(received.type()).isEqualTo(APPLICATION_TYPE);
            softly.assertThat(received.payload()).hasSize(PAYLOAD_SIZE);
            final List<Integer> types = passage.writtenFrameTypes();
            softly.assertThat(types.subList(writtenBefore, writtenBefore + 2))
                    .containsExactly(PING_TYPE, APPLICATION_TYPE);
            softly.assertAll();
        }
    }
}
