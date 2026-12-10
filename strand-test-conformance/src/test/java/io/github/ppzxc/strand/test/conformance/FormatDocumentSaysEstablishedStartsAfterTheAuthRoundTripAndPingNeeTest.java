package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class FormatDocumentSaysEstablishedStartsAfterTheAuthRoundTripAndPingNeeTest {

    @Test
    void formatDocumentSaysEstablishedStartsAfterTheAuthRoundTripAndPingNeedsTheGate() throws IOException {
        final String format = AuthSpecTest.read(AuthSpecTest.FORMAT);
        final int precondition = format.indexOf("### 8.1 전제 조건");
        final int settings = format.indexOf("### 8.2 설정 항목");
        final String preconditionText = format.substring(precondition, settings);
        assertSoftly(softly -> {
            softly.assertThat(format).contains("`established`가 `true`이면 러너가 표준 수립 순서(3.3절)를 실행하고");
            softly.assertThat(preconditionText).contains("AUTH").doesNotContain("상대 HELLO에 `ACK`를 보내기 전에 `ping`");
        });
    }

    @Test
    void schemaFileKnowsTheAuthSetupTheTimeoutAndTheAuthFrame() throws IOException {
        final String schema = AuthSpecTest.read(AuthSpecTest.SCHEMA);
        assertSoftly(softly -> {
            softly.assertThat(schema)
                    .contains("\"auth_timeout_ms\"")
                    .contains("\"frame_auth\"")
                    .contains("\"auth\"");
            softly.assertThat(schema).contains("credential_lifetime");
            softly.assertThat(schema)
                    .contains("\"const\": \"client\"")
                    .contains("\"required\": [\"decision\"]")
                    .contains("\"required\": [\"lifetime_seconds\"]")
                    .contains("\"pattern\": \"\\\\S\"");
        });
    }
}
