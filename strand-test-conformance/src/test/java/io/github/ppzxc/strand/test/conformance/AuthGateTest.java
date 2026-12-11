package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class AuthGateTest {

    private static final String ZERO_STREAM = "0000000000000000";
    private static final String ZERO_AUTH_FIELD = "0000";
    private static final String AUTH_ACK =
            "00000010" + "0005" + "01" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD;
    private static final String AUTH_REQUEST =
            "00000010" + "0005" + "00" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD;

    private static String recv(final String hex) {
        return "{\"kind\":\"recv\",\"hex\":\"" + hex + "\",\"send\":[],\"events\":[]}";
    }

    private static JsonObject vector(final String... steps) {
        return JsonParser.parseString("{\"setup\":{},\"steps\":[" + String.join(",", steps) + "]}")
                .getAsJsonObject();
    }

    @Test
    void anAuthAckIsKnownOnceItArrivesSplitAcrossRecvSteps() {
        final JsonObject vector = vector(recv(AUTH_ACK.substring(0, 10)), recv(AUTH_ACK.substring(10)));

        assertThat(AuthGate.ackReceivedThrough(vector)).containsExactly(false, true);
    }

    @Test
    void anAuthRequestIsNotAnAuthAck() {
        assertThat(AuthGate.ackReceivedThrough(vector(recv(AUTH_REQUEST)))).containsExactly(false);
    }

    @Test
    void aDisconnectForgetsTheAuthAckOfTheEndedConnection() {
        final String disconnect = "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}";
        final JsonObject vector = vector(recv(AUTH_ACK), disconnect, recv(AUTH_REQUEST));

        assertThat(AuthGate.ackReceivedThrough(vector)).containsExactly(true, true, false);
    }
}
