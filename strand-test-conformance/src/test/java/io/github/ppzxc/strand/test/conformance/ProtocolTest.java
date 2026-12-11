package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ProtocolTest {

    @Test
    void helloParameterNumbersNamesAndDefaultsComeFromOneTable() {
        assertSoftly(softly -> {
            softly.assertThat(Protocol.HELLO_PARAM_NAMES)
                    .containsEntry(1, "max_frame_size")
                    .containsEntry(2, "max_concurrent_streams")
                    .containsEntry(3, "capabilities")
                    .hasSize(3);
            softly.assertThat(Protocol.HELLO_PARAM_NAMES.values())
                    .containsExactlyElementsOf(Protocol.HELLO_DEFAULTS.keySet());
            softly.assertThat(Protocol.HELLO_DEFAULTS.get("max_frame_size")).isEqualTo(65_536L);
            softly.assertThat(VectorSchema.HELLO_PARAMS.names())
                    .containsExactlyElementsOf(Protocol.HELLO_DEFAULTS.keySet());
        });
    }

    @Test
    void configLimitReadsTheVectorsValueOrTheSpecifiedDefault() {
        final JsonObject given =
                JsonParser.parseString("{\"config\":{\"ack_timeout_ms\":1000}}").getAsJsonObject();
        assertSoftly(softly -> {
            softly.assertThat(Protocol.configLimit(given, Protocol.ACK_TIMEOUT_MS))
                    .isEqualTo(1000L);
            softly.assertThat(Protocol.configLimit(given, Protocol.AUTH_TIMEOUT_MS))
                    .isEqualTo(10_000L);
            softly.assertThat(Protocol.configLimit(new JsonObject(), Protocol.ACK_TIMEOUT_MS))
                    .isEqualTo(5000L);
            softly.assertThat(VectorSchema.SETUP_CONFIG.names())
                    .containsExactlyElementsOf(Protocol.CONFIG_DEFAULTS.keySet());
            softly.assertThatThrownBy(() -> Protocol.configLimit(given, "ack_timeout"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ack_timeout");
        });
    }

    @Test
    void statusAndErrorCodeNamesAreInCodeOrder() {
        assertSoftly(softly -> {
            softly.assertThat(Protocol.STATUS_NAMES.indexOf("OK")).isZero();
            softly.assertThat(Protocol.STATUS_NAMES.indexOf("UNAUTHENTICATED")).isEqualTo(16);
            softly.assertThat(Protocol.ERROR_CODE_NAMES.indexOf("NO_ERROR")).isZero();
            softly.assertThat(Protocol.ERROR_CODE_NAMES.indexOf("UNAUTHENTICATED"))
                    .isEqualTo(7);
        });
    }
}
