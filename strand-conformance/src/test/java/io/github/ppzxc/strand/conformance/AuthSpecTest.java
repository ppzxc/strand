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

    static final Path ROOT = RequirementIndex.repositoryRoot();
    static final Path SPEC = RequirementIndex.specificationFile();
    static final Path FORMAT = ROOT.resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");
    static final Path SCHEMA = ROOT.resolve("strand-conformance/schema/vector-format-2.schema.json");
    static final Path GLOSSARY = ROOT.resolve("GLOSSARY.md");

    static final Pattern HEADING = Pattern.compile("^(#{2,4}) (\\d+(?:\\.\\d+)*)\\.?\\s(.*)$");

    static String read(final Path file) throws IOException {
        return String.join("\n", Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map parses specification sections on one test thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, String> sections() throws IOException {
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
                body = sectionBody();
            }
            body.append(line).append('\n');
        }
        result.put(current, body.toString());
        return result;
    }

    static StringBuilder sectionBody() {
        return new StringBuilder();
    }

    static String section(final String number) throws IOException {
        final String text = sections().get(number);
        assertThat(text).as("%s절", number).isNotNull();
        return text;
    }

    static List<String> sectionsContaining(final String needle) throws IOException {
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
}
