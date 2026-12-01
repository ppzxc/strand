package io.github.ppzxc.strand.integration.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.Certainty;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@NullMarked
class CoreTlsDeliveryTest {
    private static final byte[] PING = {1, 2, 3, 4, 5, 6, 7, 8};

    private static int sum(final List<Integer> values) {
        return values.stream().mapToInt(Integer::intValue).sum();
    }

    @FunctionalInterface
    private interface Scenario {
        boolean run(TlsFixture fixture) throws IOException, InterruptedException, GeneralSecurityException;
    }

    private static void whenSocketStaysBlocked(
            final String protocol, final int reservedPackets, final Scenario scenario)
            throws IOException, InterruptedException, GeneralSecurityException {
        for (int attempt = 0; attempt < 10; attempt++) {
            try (TlsFixture fixture = new TlsFixture(protocol, reservedPackets)) {
                if (scenario.run(fixture)) {
                    return;
                }
            }
        }
        throw new AssertionError("쓰기 막힘이 유지되는 실행을 얻지 못했다");
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void plaintextConsumptionIsReportedPerFrameAndDiffersFromCiphertextWrites(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {
        try (TlsFixture fixture = new TlsFixture(protocol, 2)) {
            final byte[] payload = new byte[40_000];
            Arrays.fill(payload, (byte) 5);
            final int frameLength = 4 + 16 + payload.length;
            fixture.request(payload);
            final byte[] wire = fixture.read(frameLength);
            assertThat(OpenEndpoint.typeOf(wire)).isEqualTo(OpenEndpoint.REQUEST_TYPE);
            final List<Integer> plain = fixture.plaintextReports();
            assertThat(plain).as("프레임 하나가 여러 wrap에 나뉘어 소비된다").hasSizeGreaterThan(1);
            assertThat(plain.get(0) > 0 && plain.get(0) < frameLength).isTrue();
            assertThat(sum(plain)).isEqualTo(frameLength);
            assertThat(sum(fixture.ciphertextWrites()))
                    .as("암호문 쓰기량은 평문 소비량과 같은 값이 아니다")
                    .isGreaterThan(frameLength);
            fixture.closeAndSettle();
            assertThat(fixture.allReleased()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void partialPlaintextConsumptionFinishesTheFrameBeforeReset(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {
        try (TlsFixture fixture = new TlsFixture(protocol, 2)) {
            final byte[] payload = new byte[512 * 1024];
            Arrays.fill(payload, (byte) 9);
            final int frameLength = 4 + 16 + payload.length;
            final long ticket = fixture.request(payload);

            for (int i = 0; i < 2000 && fixture.budgetBlocks() == 0; i++) {
                Thread.sleep(2);
            }
            final List<Integer> plain = fixture.plaintextReports();
            assertThat(fixture.budgetBlocks()).isPositive();
            assertThat(fixture.zeroCiphertextWrites()).isPositive();
            assertThat(fixture.partialCiphertextWrites())
                    .as("암호문이 일부만 실제로 쓰인 적이 있다")
                    .isPositive();
            assertThat(sum(plain) > 0 && sum(plain) < frameLength).isTrue();

            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            assertThat(events.get(0).certainty()).hasValue(Certainty.UNKNOWN);

            final byte[] wire = fixture.read(frameLength + 24);
            final List<byte[]> frames = OpenEndpoint.frames(wire);
            assertThat(frames).hasSize(2);
            assertThat(frames.get(0)).hasSize(frameLength);
            assertThat(OpenEndpoint.typeOf(frames.get(1))).isEqualTo(OpenEndpoint.FRAME_TYPE_RESET);
            fixture.closeAndSettle();
            assertThat(fixture.allReleased()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void withdrawalBeforeAnyPlaintextIsConsumedLeavesNoFrameOnTheWire(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {

        whenSocketStaysBlocked(protocol, 1, fixture -> {
            fixture.blockSocket(PING);
            final boolean withdrawnAtZero = fixture.withdrawRequestBeforePlaintext(new byte[100]);
            if (!withdrawnAtZero) {
                return false;
            }
            final List<Event> events = fixture.drainEvents();
            assertThat(events).hasSize(1);
            assertThat(events.get(0).certainty()).hasValue(Certainty.NOT_PROCESSED);

            fixture.closeGracefully();
            final List<byte[]> frames = OpenEndpoint.frames(fixture.readToEnd());
            assertThat(frames)
                    .extracting(OpenEndpoint::typeOf)
                    .as("PING만 도착하고 철회한 요청 프레임은 없다")
                    .containsOnly(2);
            assertThat(frames).allMatch(OpenEndpoint::isComplete);
            fixture.awaitChannelClose();
            fixture.settleEventLoop();
            assertThat(fixture.allReleased()).isTrue();
            return true;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void lastPlaintextConsumptionIsNotTlsOrTransportCleanup(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {
        final int frameLength = 4 + 16 + 1000;
        whenSocketStaysBlocked(protocol, 2, fixture -> {
            fixture.blockSocket(PING);
            final int[] state = fixture.finalPlaintextState(new byte[1000]);
            if (state[0] != frameLength || state[1] != 0) {
                return false;
            }
            assertThat(state[2]).isGreaterThan(frameLength);
            assertThat(state[3]).as("TLS 송신 방향이 아직 열려 있다").isEqualTo(1);
            assertThat(state[4]).as("실제 통로가 아직 열려 있다").isEqualTo(1);

            fixture.closeGracefully();
            final List<byte[]> frames = OpenEndpoint.frames(fixture.readToEnd());
            assertThat(frames.get(frames.size() - 1)).hasSize(frameLength);
            assertThat(OpenEndpoint.typeOf(frames.get(frames.size() - 1))).isEqualTo(OpenEndpoint.REQUEST_TYPE);
            fixture.awaitChannelClose();
            fixture.settleEventLoop();
            assertThat(fixture.tlsOutboundDone()).isTrue();
            assertThat(fixture.channelOpen()).isFalse();
            assertThat(fixture.allReleased()).isTrue();
            final List<Event> events = fixture.drainEvents();
            assertThat(events).extracting(Event::kind).contains(Event.Kind.RESULT, Event.Kind.CLOSED);
            return true;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void abortWithUnsentCiphertextReleasesEveryBufferAndResultIsUnknown(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {
        final int frameLength = 4 + 16 + 1000;
        whenSocketStaysBlocked(protocol, 2, fixture -> {
            fixture.blockSocket(PING);
            final int[] state = fixture.finalPlaintextState(new byte[1000]);
            final boolean consumedButUnsent = state[0] == frameLength && state[2] > 0;
            if (!consumedButUnsent) {
                return false;
            }
            fixture.closeAndSettle();
            final List<Event> events = fixture.drainEvents();
            final Event result = events.stream()
                    .filter(e -> e.kind() == Event.Kind.RESULT)
                    .findFirst()
                    .get();
            assertThat(result.certainty()).hasValue(Certainty.UNKNOWN);
            assertThat(fixture.allReleased()).isTrue();
            return true;
        });
    }
}
