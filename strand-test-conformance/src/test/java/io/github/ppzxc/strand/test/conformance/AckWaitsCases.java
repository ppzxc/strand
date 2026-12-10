package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AckWaitsCases {
    private AckWaitsCases() {}

    static JsonObject parseVector(final String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    static String pingStart(final String payload) {
        return "{\"kind\":\"ping\",\"payload\":\"" + payload + "\"," + "\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
    }

    static String advance(final long stepMillis) {
        return "{\"kind\":\"advance\",\"ms\":" + stepMillis + ",\"send\":[],\"events\":[]}";
    }

    static String recv(final String hex) {
        return "{\"kind\":\"recv\",\"hex\":\"" + hex + "\",\"send\":[],\"events\":[]}";
    }

    static String recvMessage(final String opcode, final String hex) {
        return "{\"kind\":\"recv_message\",\"opcode\":\"" + opcode + "\",\"hex\":\"" + hex
                + "\",\"send\":[],\"events\":[]}";
    }

    static JsonObject limit1000(final String... steps) {
        return parseVector(
                "{\"setup\":{\"config\":{\"ack_timeout_ms\":1000}},\"steps\":[" + String.join(",", steps) + "]}");
    }

    static JsonObject websocketLimit1000(final String... steps) {
        return parseVector("{\"setup\":{\"transport\":\"websocket\",\"config\":{\"ack_timeout_ms\":1000}},"
                + "\"steps\":[" + String.join(",", steps) + "]}");
    }

    static JsonObject authLimit(final long ackMs, final long authMs, final String... steps) {
        return parseVector("{\"setup\":{\"config\":{\"ack_timeout_ms\":" + ackMs + ",\"auth_timeout_ms\":" + authMs
                + "}},\"steps\":[" + String.join(",", steps) + "]}");
    }
}
