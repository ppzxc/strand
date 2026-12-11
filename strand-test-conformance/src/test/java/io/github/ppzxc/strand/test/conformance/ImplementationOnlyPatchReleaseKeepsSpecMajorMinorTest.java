package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ImplementationOnlyPatchReleaseKeepsSpecMajorMinorTest {

    @Test
    void implementationOnlyPatchReleaseKeepsSpecMajorMinor() {
        assertSoftly(softly -> {
            softly.assertThat(SpecFinalizationTest.majorMinor("0.2.1"))
                    .isEqualTo(SpecFinalizationTest.majorMinor("0.2.0"));
            softly.assertThat(SpecFinalizationTest.majorMinor("0.3.0"))
                    .isNotEqualTo(SpecFinalizationTest.majorMinor("0.2.0"));
            softly.assertThat(SpecFinalizationTest.majorMinor("0.2.0-SNAPSHOT")).isEqualTo("0.2");
        });
    }

    @Test
    void glossaryHasNoPendingSpecMarkers() throws IOException {
        assertThat(SpecFinalizationTest.read(SpecFinalizationTest.GLOSSARY))
                .doesNotContain("규격에 추가 예정")
                .doesNotContain("개정 예정");
    }

    @Test
    void everyGlossaryTermLinkedToSection13IsDefinedThere() throws IOException {
        final List<String> glossary = SpecFinalizationTest.lines(SpecFinalizationTest.GLOSSARY);
        final Set<String> terms = SpecFinalizationTest.specTerms();
        final Pattern termName = Pattern.compile("^\\*\\*(.+?)\\*\\*:$");
        final List<String> missing = IntStream.range(0, glossary.size() - 1)
                .filter(i -> glossary.get(i + 1).contains("STRAND_SPECIFICATION.md#13-용어"))
                .mapToObj(i -> termName.matcher(glossary.get(i)))
                .filter(Matcher::find)
                .map(name -> name.group(1))
                .filter(name -> !terms.contains(name))
                .collect(Collectors.toList());
        assertThat(missing).as("용어집이 1.3절 정의로 링크하지만 1.3절 표에 없는 용어").isEmpty();
    }

    @Test
    void headOfLineBlockingIsDefinedInSection13() throws IOException {
        assertThat(SpecFinalizationTest.specTerms()).contains("줄 앞 막힘 (Head-of-Line Blocking)");
    }

    @Test
    void glossaryIntroFollowsPositioning() throws IOException {
        final String intro = SpecFinalizationTest.lines(SpecFinalizationTest.GLOSSARY).stream()
                .filter(l -> l.startsWith("strand는 "))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertThat(intro).doesNotContain("고성능").contains("단일 연결");
    }

    @Test
    void timeoutHintIsDistinguishedFromRequestDeadline() throws IOException {
        final String row = SpecFinalizationTest.lines(SpecFinalizationTest.SPEC).stream()
                .filter(l -> l.startsWith("| `0x0001` | `timeout`"))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertThat(row).as("2.4.2절 timeout은 요청 기한(4.4.1절)과 다른 힌트임을 밝힌다").contains("4.4.1절");
    }

    @Test
    void specificationsLeaveNoVersion010Traces() throws IOException {
        final List<Path> files = Arrays.asList(SpecFinalizationTest.SPEC, SpecFinalizationTest.FORMAT);
        final List<String> contents = Arrays.asList(
                SpecFinalizationTest.read(SpecFinalizationTest.SPEC),
                SpecFinalizationTest.read(SpecFinalizationTest.FORMAT));
        assertSoftly(softly -> {
            for (int i = 0; i < files.size(); i++) {
                softly.assertThat(contents.get(i))
                        .as(Objects.requireNonNull(files.get(i).getFileName()).toString())
                        .doesNotContain("세션", "16바이트", "OVERLOAD", "vector-format-1");
            }
        });
    }

    @Test
    void examplesAreFormat2VectorsThatLoad() throws IOException {
        final List<String> blocks = SpecFinalizationTest.exampleBlocks();
        assertSoftly(softly -> {
            softly.assertThat(blocks).as("10.1~10.4 예시").hasSizeGreaterThanOrEqualTo(4);
            for (final String block : blocks) {
                final JsonObject file = JsonParser.parseString(block).getAsJsonObject();
                softly.assertThat(file.get("format").getAsInt()).isEqualTo(2);
                softly.assertThat(VectorLoader.parse("example.json", block)).isNotEmpty();
            }
        });
    }
}
