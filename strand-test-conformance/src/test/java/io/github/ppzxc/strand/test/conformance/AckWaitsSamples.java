package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AckWaitsSamples {
    private AckWaitsSamples() {}

    static void assertElapsed(final JsonObject vector, final Long... expected) {
        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(expected);
    }

    static void assertLimitIs(final JsonObject vector, final boolean expected) {
        assertThat(AckWaits.isAtLimit(vector)).isEqualTo(expected);
    }

    static void assertStartsAnyWait(final JsonObject vector, final boolean expected) {
        assertThat(AckWaits.startsAnyWait(vector)).isEqualTo(expected);
    }

    static void assertStartsAuthWait(final JsonObject vector, final boolean expected) {
        assertThat(AckWaits.startsAuthWait(vector)).isEqualTo(expected);
    }

    static void assertMaxLimitsCrossed(final JsonObject vector, final int expected) {
        assertThat(AckWaits.maxLimitsCrossedInOneAdvance(vector)).isEqualTo(expected);
    }

    static String helloAckAndHelloStart() {
        return "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]},"
                + "{\"type\":\"HELLO\"}],\"events\":[]}";
    }
}
