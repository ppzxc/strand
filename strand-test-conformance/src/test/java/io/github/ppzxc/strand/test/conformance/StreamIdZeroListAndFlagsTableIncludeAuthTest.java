package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class StreamIdZeroListAndFlagsTableIncludeAuthTest {

    @Test
    void streamIdZeroListAndFlagsTableIncludeAuth() throws IOException {
        final String streamIds = AuthSpecTest.section("2.2.5");
        final String flags = AuthSpecTest.section("2.3");
        final String terms = AuthSpecTest.section("1.3");
        assertSoftly(softly -> {
            softly.assertThat(streamIds).contains("HELLO·AUTH·PING·CLOSE");
            softly.assertThat(flags).contains("HELLO, PING, AUTH");
            softly.assertThat(terms).contains("| **확인 대기 (Ack Wait)** | HELLO·PING·AUTH");
        });
    }

    @Test
    void channelRequirementsReplaceTheNoProtectionSection() throws IOException {
        final String channel = AuthSpecTest.section("6.1");
        final String title = channel.substring(0, channel.indexOf('\n'));
        final String spec = AuthSpecTest.read(AuthSpecTest.SPEC);
        assertSoftly(softly -> {
            softly.assertThat(title).contains("채널 요구");
            softly.assertThat(spec).doesNotContain("보호 수단 없음");
            softly.assertThat(channel)
                    .contains("기밀성")
                    .contains("무결성")
                    .contains("서버 인증")
                    .contains("TLS 1.3")
                    .contains("BCP 195")
                    .contains("ALPN")
                    .contains("`strand`")
                    .contains("1.2.1절")
                    .contains("[^RFC8446]")
                    .contains("[^RFC9325]")
                    .contains("[^RFC7301]");
            softly.assertThat(channel).contains("(MUST)").doesNotContain("신뢰할 수 없는 네트워크");
        });
    }

    @Test
    void subprotocolRuleIsDefinedOnlyInSection121() throws IOException {
        final String sub = AuthSpecTest.section("1.2.1");
        final List<String> subprotocols = AuthSpecTest.sectionsContaining("Sec-WebSocket-Protocol");
        final List<String> alpnSections = AuthSpecTest.sectionsContaining("ALPN");
        assertSoftly(softly -> {
            softly.assertThat(sub).contains("Sec-WebSocket-Protocol: strand", "MUST");
            softly.assertThat(subprotocols).containsExactly("1.2.1");
            softly.assertThat(alpnSections).containsExactly("6.1");
        });
    }

    @Test
    void scopeSentenceReplacesTheProtectionDisclaimer() throws IOException {
        final String scope = AuthSpecTest.section("1.1");
        assertThat(scope).contains("오래 유지되는 단일 연결").doesNotContain("연결을 어떻게 보호할지");
    }

    @Test
    void termsDefineConnectionAuthenticationAndAuthenticatedPeer() throws IOException {
        final String terms = AuthSpecTest.section("1.3");
        final String security = AuthSpecTest.section("6.2");
        assertSoftly(softly -> {
            softly.assertThat(terms).contains("**연결 인증 (Connection Authentication)**");
            softly.assertThat(terms).contains("**인증된 상대 (Authenticated Peer)**");
            softly.assertThat(security).contains("인증된 상대", "1.3절");
        });
    }

    @Test
    void everyReferenceIsCitedAndTheFourNewOnesAreDefined() throws IOException {
        final String spec = AuthSpecTest.read(AuthSpecTest.SPEC);
        final Matcher def =
                Pattern.compile("^\\[\\^([A-Za-z0-9-]+)\\]:", Pattern.MULTILINE).matcher(spec);
        assertSoftly(softly -> {
            for (final String tag : new String[] {"RFC4422", "RFC7301", "RFC8446", "RFC9325"}) {
                softly.assertThat(spec).contains("[^" + tag + "]:");
            }
            int count = 0;
            while (def.find()) {
                count++;
                final String tag = def.group(1);
                final String references = spec.replaceAll("(?m)^\\[\\^" + tag + "\\]:.*$", "");
                softly.assertThat(references).as("인용하지 않는 각주 %s", tag).contains("[^" + tag + "]");
            }
            softly.assertThat(count).isGreaterThanOrEqualTo(9);
        });
    }

    @Test
    void glossaryPointsTheTwoTermsToSection13() throws IOException {
        final String glossary = AuthSpecTest.read(AuthSpecTest.GLOSSARY);
        assertSoftly(softly -> {
            for (final String term :
                    new String[] {"**연결 인증 (Connection Authentication)**", "**인증된 상대 (Authenticated Peer)**"}) {
                final int termStart = glossary.indexOf(term);
                softly.assertThat(termStart).as(term).isNotNegative();
                final String entry = glossary.substring(termStart, glossary.indexOf("_Avoid_", termStart));
                softly.assertThat(entry)
                        .contains("STRAND_SPECIFICATION.md#13-용어")
                        .doesNotContain("규격에 추가 예정");
            }
        });
    }

    @Test
    void formatDocumentDefinesSetupAuthTheTimeoutAndTheAuthSendItem() throws IOException {
        final String format = AuthSpecTest.read(AuthSpecTest.FORMAT);
        final Matcher row = Pattern.compile("^\\| `ack_timeout_ms` \\|.*$", Pattern.MULTILINE)
                .matcher(format);
        final String ackTimeoutRow =
                Optional.of(row).filter(Matcher::find).map(Matcher::group).orElse("");
        final boolean hasAckTimeoutRow = !ackTimeoutRow.isEmpty();
        assertSoftly(softly -> {
            softly.assertThat(format)
                    .contains("| `auth` |")
                    .contains("`auth_timeout_ms`")
                    .contains("| `AUTH` |")
                    .contains("AUTH 왕복")
                    .contains("`auth`");
            softly.assertThat(hasAckTimeoutRow).isTrue();
            softly.assertThat(ackTimeoutRow).contains("AUTH(ACK)");
        });
    }
}
