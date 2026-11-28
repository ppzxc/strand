package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PayloadOpaqueSpecTest {

    private static final Path SPEC = RequirementIndex.specificationFile();

    private static final String APPENDIX_HEADING = "## 부록 A. Protobuf 매핑 (비규범)";
    private static final Pattern PROTOBUF =
            Pattern.compile("Protobuf|Protocol Buffers|\\.proto(?![A-Za-z0-9])|PROTOBUF", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOOTNOTE_DEFINITION = Pattern.compile("^\\[\\^([A-Za-z0-9-]+)\\]:");

    private static List<String> lines() throws IOException {
        return Files.readAllLines(SPEC, StandardCharsets.UTF_8);
    }

    @Test
    void protobufMappingAppendixIsMarkedNonNormative() throws IOException {
        final List<String> lines = lines();
        final int at = lines.indexOf(APPENDIX_HEADING);
        assertThat(at).as("비규범 부록 제목").isGreaterThanOrEqualTo(0);
        assertThat(lines.subList(at + 1, Math.min(lines.size(), at + 6)))
                .as("부록이 비규범임을 본문에서도 밝힌다")
                .anyMatch(l -> l.contains("비규범"));
    }

    @Test
    void normativeBodyDoesNotMentionProtobuf() throws IOException {
        final List<String> lines = lines();
        final int appendix = lines.indexOf(APPENDIX_HEADING);
        assertThat(appendix).isGreaterThanOrEqualTo(0);
        final List<String> offending = new ArrayList<>();
        for (int i = 0; i < appendix; i++) {
            if (!FOOTNOTE_DEFINITION.matcher(lines.get(i)).find()
                    && PROTOBUF.matcher(lines.get(i)).find()) {
                offending.add((i + 1) + ": " + lines.get(i));
            }
        }
        assertThat(offending).as("규범 본문은 payload 형식을 요구하지 않는다").isEmpty();
    }

    @Test
    void everyFootnoteDefinitionIsCited() throws IOException {
        final List<String> lines = lines();
        final List<String> uncited = new ArrayList<>();
        for (final String line : lines) {
            final Matcher m = FOOTNOTE_DEFINITION.matcher(line);
            if (!m.find()) {
                continue;
            }
            final String ref = "[^" + m.group(1) + "]";
            final boolean cited =
                    lines.stream().anyMatch(l -> !FOOTNOTE_DEFINITION.matcher(l).find() && l.contains(ref));
            if (!cited) {
                uncited.add(ref);
            }
        }
        assertThat(uncited).as("인용하지 않는 각주").isEmpty();
    }
}
