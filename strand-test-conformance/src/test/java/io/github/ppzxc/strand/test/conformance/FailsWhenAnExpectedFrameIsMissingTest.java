package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class FailsWhenAnExpectedFrameIsMissingTest {

    @Test
    void failsWhenAnExpectedFrameIsMissing() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.recv("", String.format(VectorRunnerTest.PING_ACK_SEND, "0102030405060708"), "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnExpectedEventIsMissing() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED,
                VectorRunnerCases.recv(
                        VectorRunnerTest.PING,
                        String.format(VectorRunnerTest.PING_ACK_SEND, "0102030405060708"),
                        "[{\"event\":\"closed\"}]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void failsWhenAnEventIsNotExpected() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                VectorRunnerTest.ESTABLISHED, VectorRunnerCases.recv("c1de535452300000", "[]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void matchesAnUnestablishedStartAndLocalHelloWithDefaultsFilledIn() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"server\",\"established\":false,\"local_hello\":{\"max_frame_size\":16384}}",
                VectorRunnerCases.recv(
                        "c0de535452300000", "[{\"type\":\"HELLO\",\"params\":{\"max_frame_size\":16384}}]", "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void clientOpeningOutputIsMergedIntoTheFirstStep() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"client\",\"established\":false}",
                VectorRunnerCases.recv(
                        VectorRunnerTest.HELLO_RECV,
                        "[{\"type\":\"PREFACE\"},{\"type\":\"HELLO\"}," + VectorRunnerTest.HELLO_ACK_SEND
                                + ",{\"type\":\"AUTH\",\"mechanism\":\"ANONYMOUS\"}]",
                        "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void clientOpeningOutputMustBePresentInTheFirstStep() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"client\",\"established\":false}",
                VectorRunnerCases.recv(VectorRunnerTest.HELLO_RECV, "[" + VectorRunnerTest.HELLO_ACK_SEND + "]", "[]"));

        assertThatThrownBy(() -> VectorRunner.run(vector)).isInstanceOf(AssertionError.class);
    }

    @Test
    void establishedClientStartsAfterTheStandardSequence() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"client\",\"established\":true}",
                VectorRunnerCases.recv(
                        VectorRunnerTest.PING,
                        String.format(VectorRunnerTest.PING_ACK_SEND, "0102030405060708"),
                        "[]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }

    @Test
    void advanceMovesTheVirtualClockAndTheAckTimeoutIsConfigurable() {
        final ConformanceVector vector = VectorRunnerCases.vector(
                "{\"role\":\"server\",\"established\":false,\"config\":{\"ack_timeout_ms\":1000}}",
                VectorRunnerCases.recv("c0de535452300000", "[{\"type\":\"HELLO\"}]", "[]"),
                VectorRunnerCases.recv(VectorRunnerTest.HELLO_RECV, "[" + VectorRunnerTest.HELLO_ACK_SEND + "]", "[]"),
                VectorRunnerCases.step("advance", "\"ms\":999,", "[]", "[]"),
                VectorRunnerCases.step(
                        "advance", "\"ms\":2,", "[" + VectorRunnerTest.NO_ACK_CLOSE + "]", "[{\"event\":\"closed\"}]"));

        assertThatCode(() -> VectorRunner.run(vector)).doesNotThrowAnyException();
    }
}
