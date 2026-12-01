package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class AuthSpecTest {

    private static final Path ROOT = RequirementIndex.repositoryRoot();
    private static final Path SPEC = RequirementIndex.specificationFile();
    private static final Path FORMAT = ROOT.resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");
    private static final Path SCHEMA = ROOT.resolve("strand-conformance/schema/vector-format-2.schema.json");
    private static final Path GLOSSARY = ROOT.resolve("GLOSSARY.md");

    private static final Pattern HEADING = Pattern.compile("^(#{2,4}) (\\d+(?:\\.\\d+)*)\\.?\\s(.*)$");

    private static String read(final Path file) throws IOException {
        return String.join("\n", Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map parses specification sections on one test thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Map<String, String> sections() throws IOException {
        final Map<String, String> result = new LinkedHashMap<>();
        String current = null;
        StringBuilder body = new StringBuilder();
        for (final String line : Files.readAllLines(SPEC, StandardCharsets.UTF_8)) {
            final Matcher headingMatcher = HEADING.matcher(line);
            if (headingMatcher.matches()) {
                if (current != null) {
                    result.put(current, body.toString());
                }
                current = headingMatcher.group(2);
                body = new StringBuilder();
            }
            body.append(line).append('\n');
        }
        result.put(current, body.toString());
        return result;
    }

    private static String section(final String number) throws IOException {
        final String text = sections().get(number);
        assertThat(text).as("%s절", number).isNotNull();
        return text;
    }

    private static List<String> sectionsContaining(final String needle) throws IOException {
        final List<String> found = new ArrayList<>();
        for (final Map.Entry<String, String> e : sections().entrySet()) {
            if (e.getValue().contains(needle)) {
                found.add(e.getKey());
            }
        }
        return found;
    }

    @Test
    void authFrameTypeIsDefinedOnceAndTheReservedRangeMovesUp() throws IOException {
        final String spec = read(SPEC);
        final String auth = section("3.3.1");
        final String reservedTypes = section("2.2.2");
        final List<String> mechanismSections = sectionsContaining("mechanism_length");
        assertSoftly(softly -> {
            softly.assertThat(auth).contains("AUTH", "`0x0005`");
            softly.assertThat(reservedTypes).contains("`0x0000`", "`0x0006`");
            softly.assertThat(spec).doesNotContain("`0x0005`\\~`0x00FF`");
            softly.assertThat(mechanismSections).containsExactly("3.3.1");
        });
    }

    @Test
    void authSectionDefinesPayloadsMechanismsOutcomesAndTheSaslDisclaimer() throws IOException {
        final String auth = section("3.3.1");
        assertSoftly(softly -> {
            softly.assertThat(auth)
                    .contains("mechanism_length")
                    .contains("credentials")
                    .contains("credential_lifetime")
                    .contains("`0x0001`")
                    .contains("ANONYMOUS")
                    .contains("SASL")
                    .contains("프로필")
                    .contains("UNAUTHENTICATED")
                    .contains("INTERNAL_ERROR")
                    .contains("CLOSE(NO_ERROR)")
                    .contains("[^RFC4422]");
            softly.assertThat(auth).contains("PLAIN", "EXTERNAL", "OAUTHBEARER", "SCRAM", "GSSAPI");
        });
    }

    @Test
    void establishmentSectionPutsTheAuthGateOnTopOfTheAckGate() throws IOException {
        final String establishment = section("3.3");
        assertThat(establishment)
                .contains("AUTH 관문")
                .contains("CLOSE(UNAUTHENTICATED)")
                .contains("AUTH(ACK)")
                .contains("HELLO·AUTH·CLOSE")
                .contains("sequenceDiagram");
    }

    @Test
    void closeSectionAndAuthSectionAgreeOnWhenUnauthenticatedIsSent() throws IOException {

        final String close = section("3.5");
        assertThat(close).contains("UNAUTHENTICATED").contains("3.3.1절").contains("자격 증명을 폐기했다면");
    }

    @Test
    void connectionErrorSetListsTheAuthItems() throws IOException {
        final String checks = section("5.1");
        assertSoftly(softly -> {
            softly.assertThat(checks).contains("AUTH 관문", "AUTH 형태", "`0x0006`");
            softly.assertThat(checks).doesNotContain("`0x0005`\\~`0x00FF`");
        });
    }

    @Test
    void streamIdZeroListAndFlagsTableIncludeAuth() throws IOException {
        final String streamIds = section("2.2.5");
        final String flags = section("2.3");
        final String terms = section("1.3");
        assertSoftly(softly -> {
            softly.assertThat(streamIds).contains("HELLO·AUTH·PING·CLOSE");
            softly.assertThat(flags).contains("HELLO, PING, AUTH");
            softly.assertThat(terms).contains("| **확인 대기 (Ack Wait)** | HELLO·PING·AUTH");
        });
    }

    @Test
    void channelRequirementsReplaceTheNoProtectionSection() throws IOException {
        final String channel = section("6.1");
        final String title = channel.substring(0, channel.indexOf('\n'));
        final String spec = read(SPEC);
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
        final String sub = section("1.2.1");
        final List<String> subprotocols = sectionsContaining("Sec-WebSocket-Protocol");
        final List<String> alpnSections = sectionsContaining("ALPN");
        assertSoftly(softly -> {
            softly.assertThat(sub).contains("Sec-WebSocket-Protocol: strand", "MUST");
            softly.assertThat(subprotocols).containsExactly("1.2.1");
            softly.assertThat(alpnSections).containsExactly("6.1");
        });
    }

    @Test
    void scopeSentenceReplacesTheProtectionDisclaimer() throws IOException {
        final String scope = section("1.1");
        assertThat(scope).contains("오래 유지되는 단일 연결").doesNotContain("연결을 어떻게 보호할지");
    }

    @Test
    void termsDefineConnectionAuthenticationAndAuthenticatedPeer() throws IOException {
        final String terms = section("1.3");
        final String security = section("6.2");
        assertSoftly(softly -> {
            softly.assertThat(terms).contains("**연결 인증 (Connection Authentication)**");
            softly.assertThat(terms).contains("**인증된 상대 (Authenticated Peer)**");
            softly.assertThat(security).contains("인증된 상대", "1.3절");
        });
    }

    @Test
    void everyReferenceIsCitedAndTheFourNewOnesAreDefined() throws IOException {
        final String spec = read(SPEC);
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
        final String glossary = read(GLOSSARY);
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
        final String format = read(FORMAT);
        final Matcher row = Pattern.compile("^\\| `ack_timeout_ms` \\|.*$", Pattern.MULTILINE)
                .matcher(format);
        final boolean hasAckTimeoutRow = row.find();
        final String ackTimeoutRow = hasAckTimeoutRow ? row.group() : "";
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

    @Test
    void formatDocumentSaysEstablishedStartsAfterTheAuthRoundTripAndPingNeedsTheGate() throws IOException {
        final String format = read(FORMAT);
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
        final String schema = read(SCHEMA);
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
