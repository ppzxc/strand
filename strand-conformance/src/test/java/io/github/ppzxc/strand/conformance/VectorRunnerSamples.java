package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorRunnerSamples {
    private VectorRunnerSamples() {}

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    @PolicyException(
            rule = "PMD.AvoidAccessibilityAlteration",
            reason =
                    "Conformance tests need arbitrary encoded messages while OutboundMessage.of stays package-private.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static OutboundMessage messageOf(final byte[] bytes) throws ReflectiveOperationException {
        final Method factory = OutboundMessage.class.getDeclaredMethod("of", byte[].class);
        factory.setAccessible(true);
        return (OutboundMessage) factory.invoke(null, (Object) bytes);
    }

    static String frameHex(
            final String length,
            final String type,
            final String statusHex,
            final String streamId,
            final String reservedHex,
            final String payload) {
        return length + type + "00" + statusHex + streamId + "0000" + reservedHex + payload;
    }

    static List<String> sentOnce(final boolean client, final String hex) throws ReflectiveOperationException {
        final VectorRunner runner =
                new VectorRunner(client, false, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        return runner.describeMessages(Arrays.asList(messageOf(Bytes.fromHex(hex))), false);
    }

    static String expectedOf(final String frameJson) {
        return FrameQuery.expected(JsonParser.parseString(frameJson).getAsJsonObject());
    }

    static List<String> closeWithReason(final String reasonHex, final String expectedSend)
            throws ReflectiveOperationException {
        final int length = 16 + 12 + reasonHex.length() / 2;
        final String hex = frameHex(
                String.format(Locale.ROOT, "%08x", length),
                "0003",
                "00",
                "0000000000000000",
                "0000",
                VectorRunnerTest.NO_ERROR_PAYLOAD + reasonHex);
        final VectorRunner runner =
                new VectorRunner(true, false, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        return FrameDescribe.comparable(
                runner.describeMessages(Arrays.asList(messageOf(Bytes.fromHex(hex))), false),
                JsonParser.parseString(expectedSend).getAsJsonArray());
    }

    static String expectedClose(final String reasonField) {
        return "[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"" + reasonField + "}]";
    }

    static List<String> expectedCloseRendered(final String reasonField) {
        final List<String> result = new ArrayList<>();
        for (final JsonElement element :
                JsonParser.parseString(expectedClose(reasonField)).getAsJsonArray()) {
            result.add(FrameQuery.expected(element.getAsJsonObject()));
        }
        return result;
    }
}
