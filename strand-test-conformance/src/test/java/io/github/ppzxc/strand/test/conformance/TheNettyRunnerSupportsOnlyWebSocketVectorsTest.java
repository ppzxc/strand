package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TheNettyRunnerSupportsOnlyWebSocketVectorsTest {

    @Test
    void theNettyRunnerSupportsOnlyWebSocketVectors() {
        final ConformanceVector byteStream = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.recv(
                        VectorRunnerTest.PING,
                        String.format(VectorRunnerTest.PING_ACK_SEND, "0102030405060708"),
                        "[]"));

        assertSoftly(softly -> {
            softly.assertThat(ExecutionPaths.NETTY.unsupportedFeatures(byteStream))
                    .containsExactly("setup.transport");
            softly.assertThat(ExecutionPaths.NETTY.evaluate(byteStream, "v").status())
                    .isEqualTo(VectorOutcome.Status.UNSUPPORTED);
        });
    }

    @Test
    void aTextMessageClosesWithAConnectionErrorOnTheNettyPath() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.WS_ESTABLISHED,
                "{\"kind\":\"recv_message\",\"opcode\":\"text\",\"hex\":\"6869\",\"send\":["
                        + "{\"type\":\"CLOSE\",\"error_code\":\"PROTOCOL_ERROR\",\"last_stream_id\":\"0\"}],"
                        + "\"events\":[{\"event\":\"closed\"}]}");

        assertThatCode(() -> ExecutionPaths.NETTY.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void aByteStreamEndpointExpectedToSendAWebSocketCloseFails() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.step(
                        "close",
                        VectorRunnerTest.NO_ERROR_FIELD,
                        "[" + VectorRunnerTest.CLOSE_NO_ERROR + "," + VectorRunnerTest.WS_CLOSE_1000 + "]",
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aWebSocketMessageCarryingTwoFramesFails() throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(true, true, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> messages = Arrays.asList(VectorRunnerSamples.messageOf(
                Bytes.fromHex(VectorRunnerTest.PING_FRAME + VectorRunnerTest.PING_FRAME)));

        assertThatThrownBy(() -> runner.describeMessages(messages, false)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aFrameSplitAcrossTwoWebSocketMessagesFails() throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(true, true, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> messages = Arrays.asList(
                VectorRunnerSamples.messageOf(Bytes.fromHex(VectorRunnerTest.PING_FRAME.substring(0, 20))),
                VectorRunnerSamples.messageOf(Bytes.fromHex(VectorRunnerTest.PING_FRAME.substring(20))));

        assertThatThrownBy(() -> runner.describeMessages(messages, false)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aByteStreamMayCarryTwoFramesInOneMessageOrSplitAcrossMessages() throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(true, false, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> twoInOne = Arrays.asList(VectorRunnerSamples.messageOf(
                Bytes.fromHex(VectorRunnerTest.PING_FRAME + VectorRunnerTest.PING_FRAME)));
        final List<OutboundMessage> split = Arrays.asList(
                VectorRunnerSamples.messageOf(Bytes.fromHex(VectorRunnerTest.PING_FRAME.substring(0, 20))),
                VectorRunnerSamples.messageOf(
                        Bytes.fromHex(VectorRunnerTest.PING_FRAME.substring(20) + VectorRunnerTest.PING_FRAME)));

        assertSoftly(softly -> {
            softly.assertThat(runner.describeMessages(twoInOne, false)).hasSize(2);
            softly.assertThat(runner.describeMessages(split, false)).hasSize(2);
        });
    }

    @Test
    void aCleanPingMatchesItsExpectedFrame() throws ReflectiveOperationException {
        final String hex =
                VectorRunnerSamples.frameHex("00000018", "0002", "00", "0000000000000000", "0000", "0102030405060708");

        assertThat(VectorRunnerSamples.sentOnce(true, hex))
                .containsExactly(VectorRunnerSamples.expectedOf(VectorRunnerTest.PING_EXPECTED));
    }

    @Test
    void aNonZeroReservedOnAnySentFrameFails() throws ReflectiveOperationException {
        final String ping =
                VectorRunnerSamples.frameHex("00000018", "0002", "00", "0000000000000000", "0001", "0102030405060708");
        final String request = VectorRunnerSamples.frameHex("00000010", "0100", "00", "0000000000000001", "8000", "");
        final List<String> sentPing = VectorRunnerSamples.sentOnce(true, ping);
        final List<String> sentRequest = VectorRunnerSamples.sentOnce(true, request);

        assertSoftly(softly -> {
            softly.assertThat(sentPing).singleElement().asString().endsWith(" reserved=0x0001");
            softly.assertThat(sentRequest).singleElement().asString().endsWith(" reserved=0x8000");
        });
    }
}
