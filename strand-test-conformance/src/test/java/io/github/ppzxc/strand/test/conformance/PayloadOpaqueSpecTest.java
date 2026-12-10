package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class PayloadOpaqueSpecTest {

    private static final Path SPEC = RequirementIndex.specificationFile();

    private static final String APPENDIX_HEADING = "## 부록 A. Protobuf 매핑 (비규범)";
    private static final Pattern PROTOBUF =
            Pattern.compile("Protobuf|Protocol Buffers|\\.proto(?![A-Za-z0-9])|PROTOBUF", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOOTNOTE_DEF = Pattern.compile("^\\[\\^([A-Za-z0-9-]+)\\]:");

    private static List<String> lines() throws IOException {
        return Files.readAllLines(SPEC, StandardCharsets.UTF_8);
    }

    @Test
    void protobufMappingAppendixIsMarkedNonNormative() throws IOException {
        final List<String> lines = lines();
        final int headingIndex = lines.indexOf(APPENDIX_HEADING);
        assertSoftly(softly -> {
            softly.assertThat(headingIndex).as("비규범 부록 제목").isGreaterThanOrEqualTo(0);
            softly.assertThat(lines.subList(headingIndex + 1, Math.min(lines.size(), headingIndex + 6)))
                    .as("부록이 비규범임을 본문에서도 밝힌다")
                    .anyMatch(l -> l.contains("비규범"));
        });
    }

    @Test
    void normativeBodyDoesNotMentionProtobuf() throws IOException {
        final List<String> lines = lines();
        final int appendix = lines.indexOf(APPENDIX_HEADING);
        final List<String> offending = IntStream.range(0, appendix)
                .filter(i -> !FOOTNOTE_DEF.matcher(lines.get(i)).find()
                        && PROTOBUF.matcher(lines.get(i)).find())
                .mapToObj(i -> (i + 1) + ": " + lines.get(i))
                .collect(Collectors.toList());
        assertSoftly(softly -> {
            softly.assertThat(appendix).isGreaterThanOrEqualTo(0);
            softly.assertThat(offending).as("규범 본문은 payload 형식을 요구하지 않는다").isEmpty();
        });
    }

    @Test
    void everyFootnoteDefinitionIsCited() throws IOException {
        final List<String> lines = lines();
        final List<String> uncited = lines.stream()
                .map(FOOTNOTE_DEF::matcher)
                .filter(Matcher::find)
                .map(matcher -> "[^" + matcher.group(1) + "]")
                .filter(ref ->
                        lines.stream().noneMatch(l -> !FOOTNOTE_DEF.matcher(l).find() && l.contains(ref)))
                .collect(Collectors.toList());
        assertThat(uncited).as("인용하지 않는 각주").isEmpty();
    }
}
