package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorLoaderDocuments {
    private VectorLoaderDocuments() {}

    static String fileWithRole(final String role, final boolean established, final String... steps) {
        return VectorLoaderCases.file(VectorLoaderCases.vector(
                "a",
                "[\"req-a-b\"]",
                "{\"role\":\"" + role + "\",\"established\":" + established + "}",
                "[" + String.join(",", steps) + "]"));
    }

    static String authFrame(final String fields) {
        return VectorLoaderCases.recvWithSend("{\"type\":\"AUTH\"" + (fields.isEmpty() ? "" : "," + fields) + "}");
    }

    static String disconnectWithSend(final String send) {
        return "{\"kind\":\"disconnect\",\"send\":[" + send + "],\"events\":[]}";
    }

    static List<String> jsonBlocks(final String markdown) {
        final Matcher matcher =
                Pattern.compile("```json\\r?\\n(.*?)\\r?\\n```", Pattern.DOTALL).matcher(markdown);
        final List<String> blocks = new ArrayList<>();
        while (matcher.find()) {
            blocks.add(matcher.group(1));
        }
        return blocks;
    }

    static String formatDocument() throws IOException {
        final Path doc = RequirementIndex.repositoryRoot().resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");
        return new String(Files.readAllBytes(doc), StandardCharsets.UTF_8);
    }

    static List<ConformanceVector> matchingVectors(
            final List<ConformanceVector> examples, final List<ConformanceVector> candidates) {
        return examples.stream()
                .map(example -> candidates.stream()
                        .filter(candidate -> candidate.id().equals(example.id()))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("sample.json의 같은 id 벡터가 없다: " + example.id())))
                .collect(Collectors.toList());
    }

    static List<List<Object>> comparableVectors(final List<ConformanceVector> vectors) {
        return vectors.stream()
                .map(vector -> Arrays.<Object>asList(
                        vector.description(),
                        vector.requirements(),
                        VectorLoaderNotes.withoutHexSpaces(vector.setup()),
                        vector.steps().stream()
                                .map(VectorLoaderNotes::withoutHexSpaces)
                                .collect(Collectors.toList())))
                .collect(Collectors.toList());
    }

    static String firstJsonBlockOfSection2() throws IOException {
        final String doc = formatDocument();
        final Matcher section = Pattern.compile("(?m)^## 2\\. [^\\n]*$(.*?)(?=^## |\\z)", Pattern.DOTALL)
                .matcher(doc);
        assertThat(section.find()).as("형식 문서 2절").isTrue();
        final List<String> blocks = jsonBlocks(section.group(1));
        assertThat(blocks).as("2절의 json 블록").isNotEmpty();
        return blocks.get(0);
    }
}
