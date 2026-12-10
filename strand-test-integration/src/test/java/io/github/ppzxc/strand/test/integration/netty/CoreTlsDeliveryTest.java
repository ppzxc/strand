package io.github.ppzxc.strand.test.integration.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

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

    private static TlsFixture open(final String protocol, final int reservedPackets)
            throws IOException, GeneralSecurityException, InterruptedException {
        return new TlsFixture(protocol, reservedPackets);
    }

    private static boolean whenSocketStaysBlocked(
            final String protocol, final int reservedPackets, final Scenario scenario)
            throws IOException, InterruptedException, GeneralSecurityException {
        boolean completed = false;
        for (int attempt = 0; attempt < 10 && !completed; attempt++) {
            try (TlsFixture fixture = open(protocol, reservedPackets)) {
                completed = scenario.run(fixture);
            }
        }
        return completed;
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
            final int type = OpenEndpoint.typeOf(wire);
            final List<Integer> plain = fixture.plaintextReports();
            final boolean firstWritePartial = !plain.isEmpty() && plain.get(0) > 0 && plain.get(0) < frameLength;
            final List<Integer> ciphertextWrites = fixture.ciphertextWrites();
            fixture.closeAndSettle();
            final boolean allReleased = fixture.allReleased();
            assertSoftly(softly -> {
                softly.assertThat(type).isEqualTo(OpenEndpoint.REQUEST_TYPE);
                softly.assertThat(plain).as("프레임 하나가 여러 wrap에 나뉘어 소비된다").hasSizeGreaterThan(1);
                softly.assertThat(firstWritePartial).isTrue();
                softly.assertThat(sum(plain)).isEqualTo(frameLength);
                softly.assertThat(sum(ciphertextWrites))
                        .as("암호문 쓰기량은 평문 소비량과 같은 값이 아니다")
                        .isGreaterThan(frameLength);
                softly.assertThat(allReleased).isTrue();
            });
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
            final int budgetBlocks = fixture.budgetBlocks();
            final int zeroWrites = fixture.zeroCiphertextWrites();
            final int partialWrites = fixture.partialCiphertextWrites();
            final boolean partialPlaintext = sum(plain) > 0 && sum(plain) < frameLength;

            fixture.cancel(ticket);
            final List<Event> events = fixture.drainEvents();
            final Certainty certainty = events.get(0).certainty().get();

            final byte[] wire = fixture.read(frameLength + 24);
            final List<byte[]> frames = OpenEndpoint.frames(wire);
            fixture.closeAndSettle();
            final boolean allReleased = fixture.allReleased();
            assertSoftly(softly -> {
                softly.assertThat(budgetBlocks).isPositive();
                softly.assertThat(zeroWrites).isPositive();
                softly.assertThat(partialWrites).as("암호문이 일부만 실제로 쓰인 적이 있다").isPositive();
                softly.assertThat(partialPlaintext).isTrue();
                softly.assertThat(certainty).isEqualTo(Certainty.UNKNOWN);
                softly.assertThat(frames).hasSize(2);
                softly.assertThat(frames.get(0)).hasSize(frameLength);
                softly.assertThat(OpenEndpoint.typeOf(frames.get(1))).isEqualTo(OpenEndpoint.FRAME_TYPE_RESET);
                softly.assertThat(allReleased).isTrue();
            });
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void withdrawalBeforeAnyPlaintextIsConsumedLeavesNoFrameOnTheWire(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {

        assertThat(whenSocketStaysBlocked(protocol, 1, BlockedScenarios::withdrawBeforePlaintext))
                .as("쓰기 막힘이 유지되는 실행을 얻는다")
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void lastPlaintextConsumptionIsNotTlsOrTransportCleanup(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {
        assertThat(whenSocketStaysBlocked(protocol, 2, BlockedScenarios::checkFinalPlaintext))
                .as("쓰기 막힘이 유지되는 실행을 얻는다")
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void abortWithUnsentCiphertextReleasesEveryBufferAndResultIsUnknown(final String protocol)
            throws IOException, InterruptedException, GeneralSecurityException {
        assertThat(whenSocketStaysBlocked(protocol, 2, BlockedScenarios::checkAbortWithUnsentCiphertext))
                .as("쓰기 막힘이 유지되는 실행을 얻는다")
                .isTrue();
    }

    private static final class BlockedScenarios {
        static boolean withdrawBeforePlaintext(final TlsFixture fixture)
                throws IOException, InterruptedException, GeneralSecurityException {
            fixture.blockSocket(PING);
            final boolean withdrawnAtZero = fixture.withdrawRequestBeforePlaintext(new byte[100]);
            final boolean ready = withdrawnAtZero;
            if (ready) {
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
            }
            return ready;
        }

        static boolean checkFinalPlaintext(final TlsFixture fixture)
                throws IOException, InterruptedException, GeneralSecurityException {
            final int frameLength = 4 + 16 + 1000;
            fixture.blockSocket(PING);
            final int[] state = fixture.finalPlaintextState(new byte[1000]);
            final boolean ready = state[0] == frameLength && state[1] == 0;
            if (ready) {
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
            }
            return ready;
        }

        static boolean checkAbortWithUnsentCiphertext(final TlsFixture fixture)
                throws IOException, InterruptedException, GeneralSecurityException {
            final int frameLength = 4 + 16 + 1000;
            fixture.blockSocket(PING);
            final int[] state = fixture.finalPlaintextState(new byte[1000]);
            final boolean consumedButUnsent = state[0] == frameLength && state[2] > 0;
            final boolean ready = consumedButUnsent;
            if (ready) {
                fixture.closeAndSettle();
                final List<Event> events = fixture.drainEvents();
                final Event result = events.stream()
                        .filter(e -> e.kind() == Event.Kind.RESULT)
                        .findFirst()
                        .get();
                assertThat(result.certainty()).hasValue(Certainty.UNKNOWN);
                assertThat(fixture.allReleased()).isTrue();
            }
            return ready;
        }
    }
}
